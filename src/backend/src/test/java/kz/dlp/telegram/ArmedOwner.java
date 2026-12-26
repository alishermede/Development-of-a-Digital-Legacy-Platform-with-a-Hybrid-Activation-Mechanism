package kz.dlp.telegram;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import kz.dlp.OwnerClient;
import kz.dlp.TestOwners;
import kz.dlp.TestPersons;
import kz.dlp.TestPersons.Holder;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * An owner with everything an attacker could want: trusted persons (k = n) and a recipient with real keys, a person who
 * has not answered the invitation yet, and a capsule with a content and its shares. For the attack tests (DIP-34).
 */
final class ArmedOwner {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    final List<Holder> trusted;
    final Holder recipient;
    /** A recipient of the same owner, but not of the capsule. */
    final Holder otherRecipient;
    final long telegramUserId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    final UUID invited;
    final UUID capsule = UUID.randomUUID();
    OwnerClient client;

    private final int port;
    private final JdbcClient jdbc;
    private final MutableSecurityClock clock;
    private final DueEventProcessor dueEvents;

    ArmedOwner(int port, JdbcClient jdbc, MutableSecurityClock clock, DueEventProcessor dueEvents, int k) {
        this.port = port;
        this.jdbc = jdbc;
        this.clock = clock;
        this.dueEvents = dueEvents;
        client = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(id(), telegramUserId).update();
        trusted = IntStream.range(0, k)
                .mapToObj(i -> TestPersons.verified(client, jdbc, "TRUSTED_PERSON")).toList();
        recipient = TestPersons.verified(client, jdbc, "RECIPIENT");
        otherRecipient = TestPersons.verified(client, jdbc, "RECIPIENT");
        invited = UUID.fromString(client.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"RECIPIENT\"],"
                + "\"name\":\"Дана\",\"phone\":\"+77010000001\"}").path("personId").asString());
        client.expect(200, "PUT", "/api/v1/activation/settings", "{\"checkInIntervalDays\":1,\"checkInTime\":\"10:00\","
                + "\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\"],\"k\":" + k
                + ",\"waitingPeriodDays\":7}");
        client.expect(201, "POST", "/api/v1/capsules", newCapsule(capsule, recipient.personId()));
        client.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", shares(1, upload(1), trusted));
    }

    UUID id() {
        return client.owner().id();
    }

    static String newCapsule(UUID id, UUID recipientId) {
        return "{\"id\":\"" + id + "\",\"encryptedTitle\":\"" + b64(45) + "\",\"ownerWrappedKey\":\"" + b64(61)
                + "\",\"releaseDelayDays\":0,\"recipientIds\":[\"" + recipientId + "\"]}";
    }

    String upload(int keyVersion) {
        return TestPersons.upload(port, client, capsule, keyVersion, TestOwners.bytes(100));
    }

    /** The shares of a key version for these persons, all of whom are needed. */
    static String shares(int keyVersion, @Nullable String uploadId, List<Holder> persons) {
        String shares = String.join(",", persons.stream().map(person -> "{\"trustedPersonId\":\"" + person.personId()
                + "\",\"sealedShare\":\"" + b64(85) + "\"}").toList());
        return "{\"keyVersion\":" + keyVersion + (uploadId == null ? "" : ",\"uploadId\":\"" + uploadId + "\"")
                + ",\"k\":" + persons.size() + ",\"n\":" + persons.size() + ",\"scheme\":\""
                + (persons.size() == 1 ? "copy" : "shamir") + "\",\"encryptedTitle\":\"" + b64(45)
                + "\",\"ownerWrappedKey\":\"" + b64(61) + "\",\"shares\":[" + shares + "]}";
    }

    /** From NOT_ARMED to CHECK_IN_PENDING: the first check-in went out at the returned time. */
    Instant firstCheckIn() {
        client.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = clock.now().atZone(ALMATY).toLocalDate().plusDays(1).atTime(LocalTime.of(10, 0))
                .atZone(ALMATY).toInstant();
        moveTo(scheduled);
        return scheduled;
    }

    /** From NOT_ARMED through three unanswered check-ins to AWAITING_CONFIRMATION. */
    void askTrustedPersons() {
        Instant scheduled = firstCheckIn();
        moveTo(scheduled.plus(Duration.ofDays(2)));
        moveTo(scheduled.plus(Duration.ofDays(3)));
        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
    }

    /** Every trusted person confirms and the waiting period passes, notice by notice. */
    void release() {
        for (Holder holder : trusted) {
            TestPersons.mini(port, holder, clock.now(), "POST", "/api/v1/mini/confirmations/" + id(),
                    confirmation(holder), 202, null);
        }
        for (int day = 0; day < 7; day++) {
            moveTo(clock.now().plus(Duration.ofDays(1)));
        }
    }

    String confirmation(Holder holder) {
        JsonNode task = task(holder);
        return TestPersons.confirmation(id(), holder.personId(), task.path("activationId").asString(),
                clock.now().toString(), TestPersons.items(task, (share, key) -> TestOwners.bytes(80)), holder.key());
    }

    JsonNode task(Holder holder) {
        return TestPersons.mini(port, holder, clock.now(), "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
    }

    JsonNode activation() {
        return client.expect(200, "GET", "/api/v1/activation", null);
    }

    /** One event of the process, and a new session, because the old one ends after half an hour. */
    private void moveTo(Instant time) {
        clock.tick(Duration.between(clock.now(), time));
        dueEvents.processDue();
        login();
    }

    void login() {
        client = new OwnerClient(port, TestOwners.login(jdbc, id(), clock.now()));
    }

    static String b64(int bytes) {
        return Base64.getEncoder().encodeToString(TestOwners.bytes(bytes));
    }
}
