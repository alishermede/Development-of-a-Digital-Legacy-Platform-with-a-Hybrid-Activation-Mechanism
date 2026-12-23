package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class FileExportHttpTests {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    @LocalServerPort int port;
    @Autowired SecurityClock clock;
    private URI url(String path) { return URI.create("http://127.0.0.1:" + port + "/api/v1/mini/file-exports" + path); }

    @Test
    void uploadNeedsTelegramButReadUsesOnlyTheOneReadCapability() throws Exception {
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
        for (String type : new String[] {"application/octet-stream", "application/json"}) {
            HttpRequest request = HttpRequest.newBuilder(url(""))
                    .header("X-Telegram-Init-Data", TestInitData.of(9_001_002, clock.now()))
                    .header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofByteArray(new byte[28])).build();
            assertThat(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(type.equals("application/json") ? 415 : 422);
        }
    }
}
