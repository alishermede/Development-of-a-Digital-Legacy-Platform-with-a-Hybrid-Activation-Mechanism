package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.Socket;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.dlp.TestOwners;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import kz.dlp.TestInitData;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.SecurityClock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.file-exports.upload-timeout=500ms")
@Import(TestcontainersConfiguration.class)
class FileExportHttpTests {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    @LocalServerPort int port;
    @Autowired SecurityClock clock;
    @Autowired JdbcClient jdbc;
    private URI url(String path) { return URI.create("http://127.0.0.1:" + port + "/api/v1/mini/file-exports" + path); }

    @Test
    void uploadNeedsTelegramButReadUsesOnlyTheOneReadCapability() throws Exception {
        recipient(9_001_001, true);
        byte[] opaque = new byte[40];
        opaque[12] = 42;
        HttpRequest upload = HttpRequest.newBuilder(url(""))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(opaque)).build();
        assertThat(HTTP.send(upload, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        HttpRequest allowed = HttpRequest.newBuilder(url(""))
                .header("X-Telegram-Init-Data", TestInitData.of(9_001_001, clock.now()))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(opaque)).build();
        HttpResponse<String> created = HTTP.send(allowed, HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.headers().firstValue("cache-control").orElse("")).contains("no-store");
        String token = JsonMapper.builder().build().readTree(created.body()).path("token").asString();
        HttpRequest head = HttpRequest.newBuilder(url("/" + token)).method("HEAD", HttpRequest.BodyPublishers.noBody()).build();
        assertThat(HTTP.send(head, HttpResponse.BodyHandlers.ofByteArray()).statusCode()).isEqualTo(200);
        HttpRequest read = HttpRequest.newBuilder(url("/" + token)).GET().build();
        HttpResponse<byte[]> downloaded = HTTP.send(read, HttpResponse.BodyHandlers.ofByteArray());
        assertThat(downloaded.statusCode()).isEqualTo(200);
        assertThat(downloaded.body()).containsExactly(opaque);
        assertThat(downloaded.headers().firstValue("cache-control").orElse("")).contains("no-store");
        assertThat(HTTP.send(read, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
        HttpRequest discard = HttpRequest.newBuilder(url("/" + token)).DELETE().build();
        assertThat(HTTP.send(discard, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
    }

    @Test
    void shortUploadIsInvalidAndWrongMediaTypeIsRefused() throws Exception {
        recipient(9_001_002, true);
        for (String type : new String[] {"application/octet-stream", "application/json"}) {
            HttpRequest request = HttpRequest.newBuilder(url(""))
                    .header("X-Telegram-Init-Data", TestInitData.of(9_001_002, clock.now()))
                    .header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofByteArray(new byte[28])).build();
            assertThat(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(type.equals("application/json") ? 415 : 422);
        }
    }

    @Test
    void strangersAndRecipientsBeforeTheirReleaseDateCannotUpload() throws Exception {
        recipient(9_001_003, false);
        for (long user : new long[] {9_001_003, 9_001_004}) {
            assertThat(upload(user).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void aSilentSenderTimesOutAndReleasesItsSlot() throws Exception {
        recipient(9_001_005, true);
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            String request = "POST /api/v1/mini/file-exports HTTP/1.1\r\nHost: localhost\r\n"
                    + "X-Telegram-Init-Data: " + TestInitData.of(9_001_005, clock.now())
                    + "\r\nContent-Type: application/octet-stream\r\nContent-Length: 40\r\n\r\nx";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            BufferedReader response = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.UTF_8));
            assertThat(response.readLine()).contains("408");
            // A second upload from the same user proves the first no longer reserves its place.
            assertThat(upload(9_001_005).statusCode()).isEqualTo(201);
        }
    }

    @Test
    void sendingOccasionalBytesDoesNotExtendTheTotalDeadline() throws Exception {
        recipient(9_001_007, true);
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            String headers = "POST /api/v1/mini/file-exports HTTP/1.1\r\nHost: localhost\r\n"
                    + "X-Telegram-Init-Data: " + TestInitData.of(9_001_007, clock.now())
                    + "\r\nContent-Type: application/octet-stream\r\nContent-Length: 40\r\n\r\nx";
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            Thread sender = Thread.startVirtualThread(() -> {
                try {
                    for (int i = 1; i < 40; i++) {
                        Thread.sleep(100);
                        socket.getOutputStream().write('x');
                        socket.getOutputStream().flush();
                    }
                } catch (java.io.IOException | InterruptedException stopped) { }
            });
            try {
                BufferedReader response = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                        StandardCharsets.UTF_8));
                assertThat(response.readLine()).contains("408");
            } finally { sender.interrupt(); sender.join(1000); }
        }
    }

    private HttpResponse<String> upload(long user) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(url(""))
                .header("X-Telegram-Init-Data", TestInitData.of(user, clock.now()))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[40])).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** Real release/recipient tables, not a mocked authorization decision. */
    private void recipient(long user, boolean available) {
        UUID owner = TestOwners.create(jdbc, clock.now()).id();
        UUID contact = UUID.randomUUID(), person = UUID.randomUUID(), capsule = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        jdbc.sql("insert into contact (id, telegram_user_id, created_at) values (?, ?, ?)")
                .params(contact, user, now).update();
        jdbc.sql("""
                insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation,
                                    invitation_expires_at, contact_id, created_at)
                values (?, ?, 'Recipient', '+77010000000', false, true, 'ACCEPTED', ?, ?, ?)""")
                .params(person, owner, now.plusDays(14), contact, now).update();
        jdbc.sql("""
                insert into capsule (id, owner_id, encrypted_title, owner_wrapped_key, key_version,
                                     release_delay_days, created_at, updated_at)
                values (?, ?, ?, ?, 1, 0, ?, ?)""")
                .params(capsule, owner, new byte[29], new byte[61], now, now).update();
        jdbc.sql("insert into capsule_recipient (capsule_id, person_id) values (?, ?)")
                .params(capsule, person).update();
        jdbc.sql("""
                insert into released_capsule (capsule_id, owner_id, activation_id, available_at, notified)
                values (?, ?, ?, ?, true)""")
                .params(capsule, owner, UUID.randomUUID(), available ? now : now.plusDays(1)).update();
        jdbc.sql("insert into released_recipient (capsule_id, person_id) values (?, ?)")
                .params(capsule, person).update();
    }
}
