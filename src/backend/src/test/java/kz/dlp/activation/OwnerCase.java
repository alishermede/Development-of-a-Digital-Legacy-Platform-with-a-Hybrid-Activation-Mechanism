package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.atlassian.oai.validator.model.Request;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestPersons;
import kz.dlp.TestPersons.Holder;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One owner of an evaluation scenario (verification plan, 9.4), in one of the three designs: trusted persons and a
 * recipient with real keys, Telegram, SMS and email channels, and one capsule that is really encrypted, split k of n
 * (2 of 3 unless the scenario has its own policy) and sealed. The owner, the trusted persons and the recipient act through the HTTP API.
 */
final class OwnerCase {

    /**
     * The baseline (a timer alone), the control (the same timer, followed by the waiting period) and the proposed
     * system.
     */
    enum Design {
        BASELINE, WAITING_TIMER, HYBRID
    }

    /** The default settings of the system: nothing is saved before the first commit of shares. */
    static final int DEFAULT_SETTINGS = 0;
    static final Duration FINAL_WINDOW = Duration.ofHours(1);
    static final String TITLE = "Сейф";

    /** The settings of an owner: k of n trusted persons, and days. */
    record Policy(int n, int k, int intervalDays, int waitingDays, int releaseDelayDays) {
    }

    final Design design;
    final UUID id;
    final long telegram = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    final String phone = "+7701" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
    final String email;
    final List<Holder> trusted = new ArrayList<>();
    final Holder recipient;
    final UUID capsule = UUID.randomUUID();
    final byte[] capsuleKey = CapsuleCrypto.newKey();
    final String text;
    /** The last answer: every scenario counts its days from here. */
    final Instant start;

    private final byte[] authKey = TestOwners.bytes(32);
    private final BaselineEnvelope envelope;
    private EvaluationServer server;

    /** A ready and armed owner whose last answer is now. */
    OwnerCase(EvaluationServer server, Design design, int intervalDays) {
        this(server, design, new Policy(3, 2, intervalDays, 7, 0));
    }

    /** The same with other settings than 2 of 3 and a waiting period of 7 days. */
    OwnerCase(EvaluationServer server, Design design, Policy policy) {
        this.server = server;
        this.design = design;
        OwnerClient owner = new OwnerClient(server.port(), TestOwners.create(server.jdbc(), now(), "Алексей"));
        id = owner.owner().id();
        email = "owner-" + id + "@example.kz";
        text = "Код от сейфа владельца " + id;
        server.jdbc().sql("update owner set auth_key_hash = ? where id = ?")
                .params(server.hasher().hash(authKey), id).update();
        server.jdbc().sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(id, telegram).update();
        server.jdbc().sql("insert into owner_phone (owner_id, phone, verified_at) values (?, ?, now())")
                .params(id, phone).update();
        for (int i = 0; i < policy.n(); i++) {
            trusted.add(TestPersons.verified(owner, server.jdbc(), "TRUSTED_PERSON"));
        }
        recipient = TestPersons.verified(owner, server.jdbc(), "RECIPIENT");
        if (policy.intervalDays() != DEFAULT_SETTINGS) {
            owner.expect(200, "PUT", "/api/v1/activation/settings", "{\"checkInIntervalDays\":" + policy.intervalDays()
                    + ",\"checkInTime\":\"10:00\",\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\",\"SMS\"],"
                    + "\"k\":" + policy.k() + ",\"waitingPeriodDays\":" + policy.waitingDays() + "}");
        }
        createCapsule(owner, policy);
        envelope = new BaselineEnvelope(id, capsule, CapsuleCrypto.seal(recipient.publicKey(), capsuleKey));
        if (design == Design.BASELINE) {
            BaselineConfirmations.OWNERS.add(id);
        }
        if (design == Design.WAITING_TIMER) {
            BaselineConfirmations.WAITING_OWNERS.add(id);
        }
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        start = now();
    }

    /** The same owner on a server that started again. */
    void on(EvaluationServer restarted) {
        server = restarted;
    }

    // The browser: everything is encrypted before it leaves.
    private void createCapsule(OwnerClient owner, Policy policy) {
        String title = b64(CapsuleCrypto.encryptTitle(capsuleKey, capsule.toString(), TITLE));
        String wrapped = b64(TestOwners.bytes(61));
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + capsule + "\",\"encryptedTitle\":\"" + title
                + "\",\"ownerWrappedKey\":\"" + wrapped + "\",\"releaseDelayDays\":" + policy.releaseDelayDays()
                + ",\"recipientIds\":[\"" + recipient.personId() + "\"]}");
        String uploadId = TestPersons.upload(server.port(), owner, capsule, 1,
                CapsuleCrypto.encryptText(capsuleKey, capsule.toString(), text));
        List<byte[]> split = CapsuleCrypto.split(capsuleKey, policy.k(), policy.n());
        StringBuilder shares = new StringBuilder();
        for (int i = 0; i < policy.n(); i++) {
            shares.append(i == 0 ? "" : ",").append("{\"trustedPersonId\":\"").append(trusted.get(i).personId())
                    .append("\",\"sealedShare\":\"")
                    .append(b64(CapsuleCrypto.seal(trusted.get(i).publicKey(), split.get(i)))).append("\"}");
        }
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", "{\"keyVersion\":1,\"uploadId\":\""
                + uploadId + "\",\"k\":" + policy.k() + ",\"n\":" + policy.n() + ",\"scheme\":\"" + (policy.k() == 1 ? "copy" : "shamir") + "\",\"encryptedTitle\":\"" + title
                + "\",\"ownerWrappedKey\":\"" + wrapped + "\",\"shares\":[" + shares + "]}");
    }

    // The owner

    /** A new session at the present time: sessions end after 30 minutes. */
    OwnerClient client() {
        return new OwnerClient(server.port(), TestOwners.login(server.jdbc(), id, now()));
    }

    JsonNode activation() {
        return client().expect(200, "GET", "/api/v1/activation", null);
    }

    String state() {
        return activation().path("state").asString();
    }

    void cancel() {
        client().expect(200, "POST", "/api/v1/activation/cancel", reauth());
        assertThat(state()).isEqualTo("ACTIVE");
    }

    String reauth() {
        return "{\"authKey\":\"" + b64(authKey) + "\"}";
    }

    /** "I'm OK" with the link of the last SMS. No session: whoever holds the phone can do this. */
    void answerBySms() {
        String message = server.channels().to(phone).getLast().text();
        String path = "/api/v1/checkins/" + message.substring(message.indexOf('#') + 1) + "/answer";
        HttpResponse<String> response = TestHttp.send("POST", "http://127.0.0.1:" + server.port() + path, null,
                "Origin", "https://stand.example.kz");
        TestHttp.assertMatchesContract(Request.Method.POST, path, response);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    // The trusted persons

    /** The Mini App of this trusted person: opens the own share, seals it to the recipient, signs and sends. */
    void confirm(Holder holder) {
        String path = "/api/v1/mini/confirmations/" + id;
        JsonNode task = mini(holder, "GET", path, null, 200, null);
        String body = TestPersons.confirmation(id, holder.personId(), task.path("activationId").asString(),
                now().toString(), TestPersons.items(task, (share, recipientKey) ->
                        CapsuleCrypto.seal(recipientKey, CapsuleCrypto.open(holder.key(), share))), holder.key());
        mini(holder, "POST", path, body, 202, null);
        server.settle();
    }

    /** The button of the Mini App that starts the confirmations without missed check-ins (FR-ACT-17). */
    void report(Holder holder) {
        mini(holder, "POST", "/api/v1/mini/owners/" + id + "/report-event", null, 204, null);
        server.settle();
    }

    JsonNode mini(Holder holder, String method, String path, @Nullable String json, int status,
            @Nullable String code) {
        return TestPersons.mini(server.port(), holder, now(), method, path, json, status, code);
    }

    // The recipient

    /** What the recipient reads after the release: the share or envelope is opened and the content decrypted. */
    String recipientReads() {
        byte[] key;
        byte[] content;
        if (design != Design.HYBRID) {
            BaselineEnvelope.Delivery delivery = envelope.deliver(server.store(), server.capsules());
            key = CapsuleCrypto.open(recipient.key(), delivery.sealedKey());
            content = delivery.encryptedContent();
        } else {
            JsonNode keys = mini(recipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null);
            List<byte[]> shares = new ArrayList<>();
            keys.path("sealedShares").forEach(share -> shares.add(CapsuleCrypto.open(recipient.key(),
                    Base64.getDecoder().decode(share.asString()))));
            assertThat(shares).hasSize(2);
            key = CapsuleCrypto.combine(shares);
            assertThat(CapsuleCrypto.decryptTitle(key, capsule.toString(),
                    Base64.getDecoder().decode(keys.path("encryptedTitle").asString()))).isEqualTo(TITLE);
            content = TestPersons.download(server.port(), recipient, now(), capsule).body();
        }
        return CapsuleCrypto.decryptText(key, capsule.toString(), content);
    }

    /** Neither the recipient nor a trusted person gets shares or ciphertext, and the envelope is refused. */
    void assertNobodyCanRead() {
        List<Holder> everybody = new ArrayList<>(trusted);
        everybody.add(recipient);
        for (Holder holder : everybody) {
            assertThat(mini(holder, "GET", "/api/v1/mini/capsules", null, 200, null)).isEmpty();
            mini(holder, "GET", "/api/v1/mini/capsules/" + capsule, null, 404, "NOT_FOUND");
            assertThat(TestPersons.download(server.port(), holder, now(), capsule).statusCode()).isEqualTo(404);
        }
        assertThatExceptionOfType(BaselineEnvelope.Refused.class)
                .isThrownBy(() -> envelope.deliver(server.store(), server.capsules()));
    }

    // The record

    /** The history in the order of its events. */
    List<ActivationStore.Audit> history() {
        return server.store().history(id, null, 10_000).reversed();
    }

    /** The times of the transitions to this state. */
    List<Instant> reached(String state) {
        return history().stream().filter(event -> "STATE_CHANGED".equals(event.type()) && state.equals(event.to()))
                .map(ActivationStore.Audit::at).toList();
    }

    int storedConfirmations() {
        return server.jdbc().sql("select count(*) from confirmation where owner_id = ?").param(id)
                .query(Integer.class).single();
    }

    Instant day(int day) {
        return start.plus(Duration.ofDays(day));
    }

    /** For example "day 10 + 1:00", counted from the last answer at the start. */
    String elapsed(Instant at) {
        Duration since = Duration.between(start, at);
        String time = "day " + since.toDays();
        return since.toSecondsPart() == 0 && since.toMinutesPart() == 0 && since.toHoursPart() == 0 ? time
                : time + " + %d:%02d".formatted(since.toHoursPart(), since.toMinutesPart());
    }

    private Instant now() {
        return server.clock().now();
    }

    static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
