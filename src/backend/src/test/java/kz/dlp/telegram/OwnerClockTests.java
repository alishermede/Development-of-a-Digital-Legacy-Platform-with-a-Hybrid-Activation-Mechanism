package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import tools.jackson.databind.JsonNode;

/**
 * The owner's clock over HTTP in the demo profile (contract v0.9.0). The business clock runs at speed 1 on the test's
 * real clock, so business time moves only when the owner moves their process.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"dl.demo.dev-port=0",
        "dl.demo.token=test-only-demo-token-0123456789abcdef", "dl.demo.clock-speed=1",
        "dl.web.origins=https://stand.example.kz"})
@ActiveProfiles("demo")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class OwnerClockTests {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String CLOCK = "/api/v1/dev/owner-clock";

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @BeforeEach
    void quiet() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("delete from confirmation_request").update();
        telegram.sent.clear();
        telegram.accepting = true;
    }

    @Test
    void movingOneOwnersProcessLeavesAnotherOwnerAsItWas() {
        Armed a = armed();
        Armed b = armed();
        Instant bNext = instant(b.owner.expect(200, "GET", "/api/v1/activation", null), "nextCheckInAt");

        JsonNode moved = a.owner.expect(200, "POST", CLOCK + "/advance", "{\"days\":31}");

        assertThat(moved.path("movedBy").asString()).isEqualTo("P31D");
        assertThat(moved.path("nextEvent").path("type").asString()).isEqualTo("REPEATED_CHECK_IN");
        JsonNode aState = a.owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(aState.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(telegram.sent).hasSize(1);
        assertThat(telegram.sent.getFirst().getChatId()).isEqualTo(Long.toString(a.telegram));

        JsonNode bState = b.owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(bState.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(instant(bState, "nextCheckInAt")).isEqualTo(bNext);
        JsonNode bClock = b.owner.expect(200, "GET", CLOCK, null);
        assertThat(bClock.path("movedBy").asString()).isEqualTo("P0D");
        assertThat(bClock.path("nextEvent").path("type").asString()).isEqualTo("SCHEDULED_CHECK_IN");
        assertThat(instant(bClock.path("nextEvent"), "at")).isEqualTo(bNext);
    }

    @Test
    void theNextEventWalksTheCheckInsUpToTheTrustedPersons() {
        Armed a = armed();
        List<String> next = new ArrayList<>();
        List<String> states = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            next.add(a.owner.expect(200, "POST", CLOCK + "/next-event", null).path("nextEvent").path("type")
                    .asString("none"));
            states.add(a.owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString());
        }

        assertThat(next).containsExactly("REPEATED_CHECK_IN", "FINAL_CHECK_IN", "CHECK_INS_EXPIRED", "none");
        assertThat(states).containsExactly("CHECK_IN_PENDING", "CHECK_IN_PENDING", "CHECK_IN_PENDING",
                "AWAITING_CONFIRMATION");
        a.owner.problem(409, "NOTHING_SCHEDULED", "POST", CLOCK + "/next-event", null);
        String movedBy = a.owner.expect(200, "GET", CLOCK, null).path("movedBy").asString();
        a.owner.problem(409, "NOTHING_SCHEDULED", "POST", CLOCK + "/advance", "{\"days\":7}");
        assertThat(a.owner.expect(200, "GET", CLOCK, null).path("movedBy").asString()).isEqualTo(movedBy);
        for (JsonNode event : a.owner.expect(200, "GET", "/api/v1/activation/history", null)) {
            assertThat(instant(event, "at")).as("history moved with the process").isBeforeOrEqualTo(clock.now());
        }
    }

    @Test
    void theClockShowsTheEndOfAReportAndMovesToIt() {
        Armed a = armed();
        jdbc.sql("""
                update activation_process set state = 'AWAITING_CONFIRMATION', stage = null, started_by = 'REPORT',
                       due_event = 'REPORT_EXPIRED', due_at = ? where owner_id = ?""")
                .params(clock.now().plus(Duration.ofDays(1)).atOffset(ZoneOffset.UTC), a.owner.owner().id()).update();
        assertThat(a.owner.expect(200, "GET", CLOCK, null).path("nextEvent").path("type").asString())
                .isEqualTo("REPORT_EXPIRED");
        assertThat(a.owner.expect(200, "POST", CLOCK + "/next-event", null).path("nextEvent").path("type").asString())
                .isEqualTo("SCHEDULED_CHECK_IN");
        assertThat(a.owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void aMoveOverTheWaitingPeriodReleasesOnceWithEveryNotice() {
        Armed a = armed();
        Instant now = clock.now();
        jdbc.sql("""
                update activation_process set state = 'WAITING_PERIOD', stage = null, due_event = 'WAITING_NOTICE',
                       due_at = ?, waiting_ends_at = ? where owner_id = ?""")
                .params(now.plus(Duration.ofDays(1)).atOffset(ZoneOffset.UTC),
                        now.plus(Duration.ofDays(7)).atOffset(ZoneOffset.UTC), a.owner.owner().id()).update();
        a.owner.expect(200, "POST", CLOCK + "/advance", "{\"days\":7}");
        assertThat(a.owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .isEqualTo("RELEASED");
        assertThat(telegram.sent).as("the notices of days 1 to 6").hasSize(6);
    }

    @Test
    void onlyTheOwnerMovesTheProcessByOneToSixtyDaysAndOnlyWhenSomethingIsScheduled() {
        OwnerClient owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        TestHttp.problem(TestHttp.send("GET", url(CLOCK), null), 401, "UNAUTHENTICATED");
        TestHttp.problem(TestHttp.send("POST", url(CLOCK + "/advance"), "{\"days\":1}", "Cookie",
                "DL_SESSION=" + owner.owner().session()), 403, "CSRF");
        owner.problem(422, "INVALID", "POST", CLOCK + "/advance", "{\"days\":0}");
        owner.problem(422, "INVALID", "POST", CLOCK + "/advance", "{\"days\":61}");
        for (int days : new int[] {1, 7, 30}) {
            owner.problem(409, "NOTHING_SCHEDULED", "POST", CLOCK + "/advance", "{\"days\":" + days + "}");
        }
        JsonNode still = owner.expect(200, "GET", CLOCK, null);
        assertThat(still.path("movedBy").asString()).as("a refused move is not recorded").isEqualTo("P0D");
        assertThat(still.has("nextEvent")).isFalse();
        assertThat(jdbc.sql("select count(*) from owner_clock where owner_id = ?").param(owner.owner().id())
                .query(Long.class).single()).isZero();
    }

    private record Armed(OwnerClient owner, long telegram) {
    }

    /** An owner with a linked Telegram account, one trusted person, one recipient and one capsule, armed. */
    private Armed armed() {
        OwnerClient owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        long telegramUser = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(owner.owner().id(), telegramUser).update();
        UUID trusted = person(owner, "TRUSTED_PERSON");
        UUID recipient = person(owner, "RECIPIENT");
        owner.expect(200, "PUT", "/api/v1/activation/settings", "{\"checkInIntervalDays\":30,\"checkInTime\":"
                + "\"10:00\",\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\"],\"k\":1,\"waitingPeriodDays\":7}");
        UUID capsule = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + capsule + "\",\"encryptedTitle\":\""
                + b64(45) + "\",\"ownerWrappedKey\":\"" + b64(61) + "\",\"recipientIds\":[\"" + recipient + "\"]}");
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", "{\"keyVersion\":1,\"uploadId\":\""
                + upload(owner, capsule) + "\",\"k\":1,\"n\":1,\"scheme\":\"copy\",\"encryptedTitle\":\"" + b64(45)
                + "\",\"ownerWrappedKey\":\"" + b64(61) + "\",\"recipients\":" + TestOwners.recipientKeys(jdbc, capsule) + ",\"shares\":[{\"trustedPersonId\":\"" + trusted
                + "\",\"sealedShare\":\"" + b64(85) + "\"}]}");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        return new Armed(owner, telegramUser);
    }

    private UUID person(OwnerClient owner, String role) {
        UUID personId = UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + role
                + "\"],\"name\":\"Айгерим\",\"phone\":\"+7709" + ThreadLocalRandom.current().nextInt(1_000_000,
                10_000_000) + "\"}").path("personId").asString());
        byte[] key = TestOwners.bytes(32);
        TestOwners.accept(jdbc, personId, key, clock.now());
        owner.expect(204, "POST", "/api/v1/persons/" + personId + "/verify-key", "{\"publicKey\":\""
                + Base64.getEncoder().encodeToString(key) + "\"}");
        return personId;
    }

    private String upload(OwnerClient owner, UUID capsule) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url("/api/v1/capsules/" + capsule + "/content")))
                .headers(owner.owner().headers("Content-Type", "application/octet-stream", "X-DL-Key-Version", "1"))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(TestOwners.bytes(100))).build();
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
            return TestHttp.json(response).path("uploadId").asString();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private static String b64(int length) {
        return Base64.getEncoder().encodeToString(TestOwners.bytes(length));
    }

    private static Instant instant(JsonNode node, String field) {
        return Instant.parse(node.path(field).asString());
    }
}
