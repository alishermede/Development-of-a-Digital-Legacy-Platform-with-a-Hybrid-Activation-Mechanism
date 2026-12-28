package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.SplitClocksTestConfiguration;
import kz.dlp.TestHttp;
import kz.dlp.TestInitData;
import kz.dlp.TestOwners;
import kz.dlp.TestPersons;
import kz.dlp.TestPersons.Holder;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.crypto.Confirmation;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/**
 * T-28 (threat model): nobody reaches an object of another owner. The operations come from {@code openapi.yaml}: every
 * one with an ID in its path needs a line in {@link #session} or {@link #mini}, so a new operation without a line fails
 * here. IDs in a body have their own tests, which name the fields; nothing finds a new field by itself. Each is sent with the IDs of a real object and a request that is right in every other way: the same request
 * works for the person who may send it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, SplitClocksTestConfiguration.class,
        TelegramTestConfiguration.class})
class ForeignObjectsTests {

    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DueEventProcessor dueEvents;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    @Autowired
    MessageQueue messages;

    ArmedOwner victim;
    ArmedOwner attacker;

    /** A request to an object; the path has the real ID. */
    record Attempt(String method, String path, Supplier<@Nullable String> body, int allowed, String... headers) {
    }

    @BeforeEach
    void twoOwners() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        telegram.accepting = true;
        emails.accepting = true;
        victim = new ArmedOwner(port, jdbc, clock, dueEvents, 1);
        attacker = new ArmedOwner(port, jdbc, clock, dueEvents, 1);
    }

    @Test
    void everyOperationWithAnIdHasALineHere() {
        Set<String> covered = new TreeSet<>(session().keySet());
        covered.addAll(mini().keySet());
        assertThat(covered).isEqualTo(operationsWithAnId()).hasSizeGreaterThan(15);
    }

    @Test
    void anotherOwnerReachesNothing() {
        Map<String, Attempt> attempts = session();
        String before = everything();
        attempts.forEach((operation, attempt) -> {
            HttpResult foreign = send(attempt, attempt.path(), attacker.client.owner().headers(attempt.headers()));
            assertThat(foreign.status()).as(operation).isEqualTo(404);
            assertThat(send(attempt, unknown(attempt.path()), attacker.client.owner().headers(attempt.headers())))
                    .as("%s: the same answer as for an ID that does not exist", operation).isEqualTo(foreign);
        });
        assertThat(everything()).isEqualTo(before);

        // The same requests of the owner of these objects.
        attempts.forEach((operation, attempt) -> assertThat(send(attempt, attempt.path(),
                victim.client.owner().headers(attempt.headers())).status()).as(operation).isEqualTo(attempt.allowed()));
    }

    /** IDs in the body: a stranger's person as a recipient or a trusted person, a stranger's capsule as a new one. */
    @Test
    void idsOfAnotherOwnerInABodyAreRefused() {
        String uploadId = attacker.upload(2);
        String before = everything();
        String path = "/api/v1/capsules/" + attacker.capsule;
        List<HttpResult> answers = List.of(
                own("POST", "/api/v1/capsules", ArmedOwner.newCapsule(UUID.randomUUID(), victim.recipient.personId())),
                own("POST", "/api/v1/capsules", ArmedOwner.newCapsule(victim.capsule, attacker.recipient.personId())),
                own("PATCH", path, "{\"recipientIds\":[\"" + victim.recipient.personId() + "\"]}"),
                own("PUT", path + "/shares", ArmedOwner.shares(2, uploadId, victim.trusted)));
        assertThat(answers).allSatisfy(answer -> assertThat(answer.status()).as(answer.body()).isIn(409, 422));
        assertThat(everything()).isEqualTo(before);
        assertThat(own("PUT", path + "/shares", ArmedOwner.shares(2, uploadId, attacker.trusted)).status())
                .isEqualTo(204);
    }

    /** An upload that another owner started cannot be committed to one's own capsule. */
    @Test
    void anUploadOfAnotherOwnerIsNotCommitted() {
        String foreign = victim.upload(2);
        attacker.upload(2);
        String before = everything();
        assertThat(own("PUT", "/api/v1/capsules/" + attacker.capsule + "/shares",
                ArmedOwner.shares(2, foreign, attacker.trusted)).status()).isIn(409, 422);
        assertThat(everything()).isEqualTo(before);
    }

    /** A report starts the process without missed check-ins, so only a trusted person of this owner may send it. */
    @Test
    void onlyATrustedPersonOfTheOwnerReportsTheEvent() {
        String operation = "POST /mini/owners/{ownerId}/report-event";
        victim.client.expect(200, "POST", "/api/v1/activation/arm", null);
        Attempt report = mini().get(operation);
        assertThat(victim.activation().path("state").asString()).isEqualTo("ACTIVE");
        String before = everything();
        List.of(stranger(), attacker.trusted.getFirst(), attacker.recipient, victim.recipient)
                .forEach(holder -> refused(operation, report, holder));
        assertThat(everything()).isEqualTo(before);

        assertThat(send(report, victim.trusted.getFirst()).status()).isEqualTo(report.allowed());
        assertThat(victim.activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** Before the release: strangers, and also the owner's own persons in the wrong role. */
    @Test
    void whileConfirmationsAreAskedOnlyTheTrustedPersonReachesTheTask() {
        attacker.askTrustedPersons();
        victim.login();
        victim.askTrustedPersons();
        Map<String, Attempt> attempts = mini();
        String before = everything();
        List<Holder> strangers = List.of(stranger(), attacker.trusted.getFirst(), attacker.recipient);
        attempts.forEach((operation, attempt) -> {
            strangers.forEach(holder -> refused(operation, attempt, holder));
            if (operation.contains("/mini/confirmations/")) {
                refused(operation, attempt, victim.recipient);
            } else if (operation.contains("/mini/capsules/")) {
                refused(operation, attempt, victim.recipient);
                refused(operation, attempt, victim.trusted.getFirst());
            }
        });
        // A confirmation for the own owner with one more item: the capsule and the recipient of the victim.
        Holder own = attacker.trusted.getFirst();
        JsonNode task = attacker.task(own);
        List<Confirmation.Item> items = new ArrayList<>(TestPersons.items(task, (share, key) -> TestOwners.bytes(80)));
        items.add(new Confirmation.Item(victim.capsule.toString(), 1, victim.recipient.personId().toString(),
                TestOwners.bytes(80)));
        TestPersons.mini(port, own, clock.now(), "POST", "/api/v1/mini/confirmations/" + attacker.id(),
                TestPersons.confirmation(attacker.id(), own.personId(), task.path("activationId").asString(),
                        clock.now().toString(), items, own.key()), 422, "ITEMS_MISMATCH");
        assertThat(everything()).isEqualTo(before);

        Holder trusted = victim.trusted.getFirst();
        for (String operation : List.of("GET /mini/confirmations/{ownerId}", "DELETE /mini/confirmations/{ownerId}",
                "POST /mini/confirmations/{ownerId}", "POST /mini/owners/{ownerId}/decline-role")) {
            assertThat(send(attempts.get(operation), trusted).status()).as(operation)
                    .isEqualTo(attempts.get(operation).allowed());
        }
    }

    /** After the release: only the recipient gets the shares and the ciphertext, not even the trusted person. */
    @Test
    void afterTheReleaseOnlyTheRecipientReachesTheCapsule() {
        victim.askTrustedPersons();
        victim.release();
        assertThat(victim.activation().path("state").asString()).isEqualTo("RELEASED");
        JsonNode keys = TestPersons.mini(port, victim.recipient, clock.now(), "GET",
                "/api/v1/mini/capsules/" + victim.capsule, null, 200, null);
        Map<String, Attempt> attempts = new TreeMap<>(mini());
        attempts.keySet().removeIf(operation -> !operation.contains("/mini/capsules/"));
        Attempt report = attempts.get("POST /mini/capsules/{capsuleId}/invalid-shares");
        String shares = "{\"sealedShares\":[" + keys.path("sealedShares").get(0) + "]}";
        attempts.put("POST /mini/capsules/{capsuleId}/invalid-shares",
                new Attempt(report.method(), report.path(), () -> shares, report.allowed()));

        String before = everything();
        List<Holder> others = List.of(stranger(), attacker.trusted.getFirst(), attacker.recipient,
                victim.trusted.getFirst(), victim.otherRecipient);
        attempts.forEach((operation, attempt) -> others.forEach(holder -> refused(operation, attempt, holder)));
        assertThat(everything()).isEqualTo(before);
        attempts.forEach((operation, attempt) -> assertThat(send(attempt, victim.recipient).status()).as(operation)
                .isEqualTo(attempt.allowed()));
    }

    /** The session of an owner opens nothing in the Mini App, and initData opens nothing in the cabinet. */
    @Test
    void oneKindOfLoginIsNotTheOther() {
        String initData = TestInitData.of(victim.trusted.getFirst().telegramUserId(), clock.now());
        session().forEach((operation, attempt) -> assertThat(send(attempt, attempt.path(),
                with(attempt.headers(), "X-Telegram-Init-Data", initData)).status()).as(operation).isEqualTo(401));
        String before = everything();
        String session = "DL_SESSION=" + victim.client.owner().session() + "; DL_CSRF=" + victim.client.owner().csrf();
        Map<String, Attempt> attempts = mini();
        attempts.put("GET /mini/me", new Attempt("GET", "/api/v1/mini/me", () -> null, 200));
        attempts.forEach((operation, attempt) -> {
            boolean json = operation.equals("POST /mini/confirmations/{ownerId}") || operation.endsWith("/invalid-shares");
            Attempt sent = new Attempt(attempt.method(), attempt.path(), () -> json ? "{}" : null, 401);
            assertThat(send(sent, sent.path(), with(attempt.headers(), "Cookie", session, "X-DL-CSRF",
                    victim.client.owner().csrf())).status()).as(operation).isEqualTo(401);
        });
        assertThat(everything()).isEqualTo(before);
    }

    /** The operations of the cabinet, in an order in which the owner can really do all of them. */
    private Map<String, Attempt> session() {
        String capsule = "/api/v1/capsules/" + victim.capsule;
        String person = "/api/v1/persons/" + victim.invited;
        // An upload that waits for its shares, so that a foreign commit has something to take.
        String uploadId = victim.upload(2);
        Map<String, Attempt> all = new LinkedHashMap<>();
        all.put("GET /capsules/{capsuleId}", new Attempt("GET", capsule, () -> null, 200));
        all.put("GET /capsules/{capsuleId}/content",
                new Attempt("GET", capsule + "/content", () -> null, 200, "Accept", "application/octet-stream"));
        all.put("PATCH /capsules/{capsuleId}", new Attempt("PATCH", capsule, () -> "{\"releaseDelayDays\":3}", 200));
        all.put("PUT /capsules/{capsuleId}/shares", new Attempt("PUT", capsule + "/shares",
                () -> ArmedOwner.shares(2, uploadId, victim.trusted), 204));
        all.put("PUT /capsules/{capsuleId}/content", new Attempt("PUT", capsule + "/content", () -> "c".repeat(100), 201,
                "Content-Type", "application/octet-stream", "X-DL-Key-Version", "3"));
        all.put("PATCH /persons/{personId}", new Attempt("PATCH", person, () -> "{\"name\":\"Чужое имя\"}", 200));
        all.put("POST /persons/{personId}/resend", new Attempt("POST", person + "/resend", () -> null, 201));
        all.put("POST /persons/{personId}/verify-key", new Attempt("POST", "/api/v1/persons/"
                + victim.trusted.getFirst().personId() + "/verify-key", () -> "{\"publicKey\":\"" + Base64
                .getEncoder().encodeToString(victim.trusted.getFirst().publicKey()) + "\"}", 204));
        all.put("DELETE /persons/{personId}", new Attempt("DELETE", person, () -> null, 204));
        all.put("DELETE /capsules/{capsuleId}", new Attempt("DELETE", capsule, () -> null, 204));
        return all;
    }

    private Map<String, Attempt> mini() {
        String task = "/api/v1/mini/confirmations/" + victim.id();
        String capsule = "/api/v1/mini/capsules/" + victim.capsule;
        String activationId = jdbc.sql("select cast(activation_id as text) from activation_process where owner_id = ?")
                .param(victim.id()).query(String.class).optional().orElse(UUID.randomUUID().toString());
        String[] confirmation = new String[1];
        Map<String, Attempt> all = new LinkedHashMap<>();
        all.put("GET /mini/confirmations/{ownerId}", new Attempt("GET", task, () -> null, 200));
        all.put("DELETE /mini/confirmations/{ownerId}",
                new Attempt("DELETE", task + "?activationId=" + activationId, () -> null, 204));
        // A real confirmation with a valid signature of the trusted person: only the sender is wrong.
        all.put("POST /mini/confirmations/{ownerId}", new Attempt("POST", task, () -> {
            if (confirmation[0] == null) {
                confirmation[0] = victim.confirmation(victim.trusted.getFirst());
            }
            return confirmation[0];
        }, 202));
        all.put("POST /mini/owners/{ownerId}/decline-role",
                new Attempt("POST", "/api/v1/mini/owners/" + victim.id() + "/decline-role", () -> null, 204));
        all.put("POST /mini/owners/{ownerId}/report-event",
                new Attempt("POST", "/api/v1/mini/owners/" + victim.id() + "/report-event", () -> null, 204));
        all.put("GET /mini/capsules/{capsuleId}", new Attempt("GET", capsule, () -> null, 200));
        all.put("GET /mini/capsules/{capsuleId}/content", new Attempt("GET", capsule + "/content", () -> null, 200,
                "Accept", "application/octet-stream"));
        all.put("POST /mini/capsules/{capsuleId}/invalid-shares", new Attempt("POST", capsule + "/invalid-shares",
                () -> "{\"sealedShares\":[\"" + ArmedOwner.b64(80) + "\"]}", 200));
        return all;
    }

    private void refused(String operation, Attempt attempt, Holder holder) {
        HttpResult foreign = send(attempt, holder);
        assertThat(foreign.status()).as(operation + ": " + foreign.body()).isEqualTo(404);
        assertThat(send(attempt, unknown(attempt.path()), initData(attempt, holder))).as(operation).isEqualTo(foreign);
    }

    private HttpResult send(Attempt attempt, Holder holder) {
        return send(attempt, attempt.path(), initData(attempt, holder));
    }

    private String[] initData(Attempt attempt, Holder holder) {
        return with(attempt.headers(), "X-Telegram-Init-Data", TestInitData.of(holder.telegramUserId(), clock.now()));
    }

    private HttpResult own(String method, String path, String body) {
        return send(new Attempt(method, path, () -> body, 0), path, attacker.client.owner().headers());
    }

    record HttpResult(int status, String body) {
    }

    private HttpResult send(Attempt attempt, String path, String... headers) {
        var response = TestHttp.send(attempt.method(), "http://127.0.0.1:" + port + path, attempt.body().get(), headers);
        Settled.await(messages);
        TestHttp.assertMatchesContract(Request.Method.valueOf(attempt.method()), path.replaceAll("\\?.*", ""), response);
        return new HttpResult(response.statusCode(), response.body());
    }

    /** The same path with IDs that do not exist. */
    private static String unknown(String path) {
        return path.replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", UUID.randomUUID().toString());
    }

    private Holder stranger() {
        return new Holder(UUID.randomUUID(), ThreadLocalRandom.current().nextLong(1,
                Long.MAX_VALUE), victim.trusted.getFirst().key());
    }

    private static String[] with(String[] headers, String... more) {
        List<String> all = new ArrayList<>(List.of(headers));
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    /** All rows of all tables, except the end of a session, which moves with every request. */
    private String everything() {
        List<String> tables = jdbc.sql("""
                select table_name from information_schema.tables
                 where table_schema = current_schema() and table_type = 'BASE TABLE'
                   and table_name not like 'qrtz%'
                 order by table_name""").query(String.class).list();
        assertThat(tables).contains("owner", "person", "capsule", "activation_process");
        StringBuilder all = new StringBuilder();
        for (String table : tables) {
            String row = "owner_session".equals(table) ? "to_jsonb(t) - 'expires_at'" : "to_jsonb(t)";
            all.append(table).append(' ').append(jdbc.sql("select count(*) || ' ' || coalesce(md5(string_agg(cast(" + row
                    + " as text), '|' order by cast(" + row + " as text))), '') from \"" + table + "\" t")
                    .query(String.class).single()).append('\n');
        }
        return all.toString();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> operationsWithAnId() {
        Map<String, Map<String, Object>> paths;
        try {
            paths = (Map<String, Map<String, Object>>) ((Map<String, Object>) new Yaml()
                    .load(Files.readString(Path.of(System.getProperty("dl.openapi.spec"))))).get("paths");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Set<String> operations = new TreeSet<>();
        paths.forEach((path, item) -> item.keySet().forEach(method -> {
            if (METHODS.contains(method) && path.matches(".*\\{\\w+Id}.*")) {
                operations.add(method.toUpperCase() + " " + path);
            }
        }));
        return operations;
    }
}
