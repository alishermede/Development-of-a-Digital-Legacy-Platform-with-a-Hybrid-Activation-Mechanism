package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestInitData;
import kz.dlp.TestOwners;
import kz.dlp.SplitClocksTestConfiguration;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableBusinessClock;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ProblemCodes;
import kz.dlp.trust.UnansweredInvitations;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.telegram.telegrambots.meta.api.objects.Update;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FR-INV-08: the name and phone of an invitation that expired without an answer are deleted, and only an anonymous
 * entry stays. The periodic job is off in tests; they call {@link UnansweredInvitations#erase()} themselves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, SplitClocksTestConfiguration.class,
        TelegramTestConfiguration.class})
class InvitationRetentionTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Columns with the name or phone that an owner typed for an invited person: the deletion must empty them. */
    private static final Set<String> INVITED_PERSON = Set.of("person.name", "person.phone");

    /**
     * Columns that never hold them: the owner's own data, codes from a fixed list, hashes, keys, signatures and
     * ciphertexts. {@code sms_emulator_number.phone} is a number whose holder subscribed it in the emulator bot
     * themselves (test stands only) and can remove with /stop; it does not come from an invitation.
     */
    private static final Set<String> OTHER = Set.of("confirmation_notice.told", "owner.email", "owner.name", "owner.language",
            "owner.time_zone", "owner.kdf_algorithm", "owner.kdf_salt", "owner.auth_key_hash",
            "owner.recovery_auth_key_hash",
            "owner.public_key", "owner.encrypted_account_key", "owner.encrypted_account_key_by_recovery_key",
            "owner.encrypted_private_key", "owner_session.token_hash", "owner_session.csrf_hash",
            "pending_registration.email", "pending_registration.language", "pending_registration.kdf_algorithm",
            "pending_registration.kdf_salt", "pending_registration.auth_key_hash",
            "pending_registration.recovery_auth_key_hash", "pending_registration.public_key",
            "pending_registration.encrypted_account_key",
            "pending_registration.encrypted_account_key_by_recovery_key",
            "pending_registration.encrypted_private_key", "pending_registration.token_hash",
            "pending_registration.time_zone", "contact.public_key",
            "contact.language", "lost_key.public_key", "person.invitation", "person.invitation_token_hash",
            "person.verified_public_key", "capsule.encrypted_title", "capsule.owner_wrapped_key",
            "capsule_content.content", "share_set.scheme", "sealed_share.sealed_to_key", "sealed_share.sealed_share",
            "share_recipient.public_key",
            "activation_settings.check_in_time", "activation_settings.time_zone", "sms_emulator_number.phone",
            "owner_telegram_link.token_hash", "owner_phone.phone", "owner_phone_code.phone",
            "owner_phone_code.code_hash", "owner_channel_request.kind", "activation_process.state",
            "activation_process.stage", "activation_process.check_in_token_hash", "activation_process.due_event",
            "activation_process.started_by",
            "audit_event.type", "audit_event.from_state", "audit_event.to_state", "audit_event.channel",
            "audit_event.result", "confirmation.issued_at", "confirmation.signature",
            "confirmation_share.sealed_share", "share_answer.issued_at", "share_answer.signature",
            "share_answer_item.sealed_share", "activation_process.pending_token_hash", "delivery.kind",
            "delivery.version", "delivery.channel", "delivery.status", "delivery.payload", "delivery_attempt.status",
            "delivery_attempt.category", "delivery_attempt.provider_message_id");

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableBusinessClock business;

    @Autowired
    BotUpdates bot;

    @Autowired
    UnansweredInvitations unanswered;

    @Autowired
    TransactionTemplate transaction;

    OwnerClient owner;
    long person;
    String phone;
    /** Unique, so that the search of the whole database finds only the person of this test. */
    String name;

    @BeforeEach
    void newOwnerAndPerson() {
        // Invitations left by other tests end now, so that each test counts only its own. "Now" is the clock of these
        // tests: other tests write to the same database by a clock of their own, which can be later.
        jdbc.sql("update person set invitation_expires_at = ? where invitation = 'SENT'")
                .param(clock.now().atOffset(ZoneOffset.UTC)).update();
        unanswered.erase();
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        person = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        phone = "+7705" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        name = "Айгерим " + UUID.randomUUID();
    }

    @Test
    void anUnansweredInvitationLosesItsNameAndPhoneAfterFourteenDays() {
        String token = invite(owner, "TRUSTED_PERSON\",\"RECIPIENT");
        UUID personId = personId(owner);
        assertThat(columnsHolding(name, phone)).as("the search finds them while they are there")
                .containsExactlyInAnyOrderElementsOf(INVITED_PERSON);

        pass(Duration.ofDays(14).minusSeconds(1));
        assertThat(unanswered.erase()).as("a second before the expiry").isZero();
        assertThat(listed(owner).path("name").asString()).isEqualTo(name);

        pass(Duration.ofSeconds(1));
        assertThat(unanswered.erase()).isEqualTo(1);
        JsonNode entry = listed(owner);
        assertThat(entry.path("id").asString()).isEqualTo(personId.toString());
        assertThat(entry.path("invitation").asString()).isEqualTo("EXPIRED");
        assertThat(entry.path("roles")).hasSize(2);
        assertThat(entry.has("name")).isFalse();
        assertThat(entry.has("phoneMasked")).isFalse();
        assertThat(columnsHolding(name, phone)).isEmpty();
        assertThat(unanswered.erase()).as("nothing left to do").isZero();

        owner.problem(409, "INVITATION_CLOSED", "POST", "/api/v1/persons/" + personId + "/resend", null);
        mini(person, "GET", "/api/v1/mini/invitations/" + token, null, 410, ProblemCodes.GONE);
        assertThat(owner.expect(200, "PATCH", "/api/v1/persons/" + personId,
                "{\"name\":\"" + name + "\",\"roles\":[\"RECIPIENT\"]}").has("name"))
                .as("an edit does not bring the name back").isFalse();
        assertThat(columnsHolding(name, phone)).isEmpty();
        invite(owner, "RECIPIENT");
        owner.expect(204, "DELETE", "/api/v1/persons/" + personId, null);
    }

    @Test
    void anExpiredRecipientStaysInTheCapsuleAsNotAccepted() {
        invite(owner, "RECIPIENT");
        UUID personId = personId(owner);
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + UUID.randomUUID() + "\",\"encryptedTitle\":\""
                + b64(45) + "\",\"ownerWrappedKey\":\"" + b64(61) + "\",\"releaseDelayDays\":0,\"recipientIds\":[\""
                + personId + "\"]}");
        pass(Duration.ofDays(14));
        assertThat(unanswered.erase()).isEqualTo(1);
        JsonNode issues = owner.expect(200, "GET", "/api/v1/activation", null).path("readinessIssues");
        assertThat(issues.toString()).contains("INVITATION_NOT_ACCEPTED", personId.toString());
        owner.problem(409, "RECIPIENT_IN_USE", "DELETE", "/api/v1/persons/" + personId, null);
    }

    @Test
    void aResendBeforeTheExpiryGivesANewTerm() {
        invite(owner, "RECIPIENT");
        UUID personId = personId(owner);
        pass(Duration.ofDays(13));
        owner.expect(201, "POST", "/api/v1/persons/" + personId + "/resend", null);
        pass(Duration.ofDays(13));
        assertThat(unanswered.erase()).isZero();
        assertThat(listed(owner).path("name").asString()).isEqualTo(name);
        pass(Duration.ofDays(1));
        assertThat(unanswered.erase()).isEqualTo(1);
    }

    @Test
    void anAnsweredInvitationIsLeftAlone() {
        String token = invite(owner, "RECIPIENT");
        bind(owner, token);
        clock.tick(Duration.ofHours(1));
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept",
                "{\"consent\":true,\"publicKey\":\"" + b64(32) + "\"}", 200, null);
        assertThat(jdbc.sql("""
                select c.key_registered_at = :now and p.accepted_at = :now from person p
                  join contact c on c.id = p.contact_id where c.telegram_user_id = :user""")
                .param("now", clock.now().atOffset(ZoneOffset.UTC)).param("user", person).query(Boolean.class).single())
                .as("the periods of the key check start now").isTrue();
        pass(Duration.ofDays(15));
        assertThat(unanswered.erase()).isZero();
        assertThat(listed(owner).path("name").asString()).isEqualTo(name);
    }

    @Test
    void theTelegramAccountOfAnUnansweredInvitationIsForgottenUnlessAnotherOwnerNeedsIt() {
        String token = invite(owner, "RECIPIENT");
        bind(owner, token);
        assertThat(contacts()).isEqualTo(1);
        OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        pass(Duration.ofDays(7));
        second = new OwnerClient(port, TestOwners.login(jdbc, second.owner().id(), clock.now()));
        String other = invite(second, "RECIPIENT");
        bind(second, other);
        pass(Duration.ofDays(7));
        assertThat(unanswered.erase()).isEqualTo(1);
        assertThat(contacts()).as("bound to the invitation of the second owner").isEqualTo(1);

        mini(person, "POST", "/api/v1/mini/invitations/" + other + "/decline", null, 204, null);
        assertThat(contacts()).as("a decline goes the same way").isZero();
    }

    @Test
    void aLostKeyIsRememberedAfterTheLastOwnerIsGone() {
        String token = invite(owner, "RECIPIENT");
        bind(owner, token);
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept",
                "{\"consent\":true,\"publicKey\":\"" + b64(32) + "\"}", 200, null);
        mini(person, "POST", "/api/v1/mini/key/lost", null, 204, null);
        mini(person, "POST", "/api/v1/mini/owners/" + owner.owner().id() + "/decline-role", null, 204, null);
        assertThat(contacts()).as("PUT /mini/key never accepts a lost key again").isEqualTo(1);
    }

    @Test
    void theFourteenDaysAreRealTimeAlsoWhenTheDemoRunsFaster() {
        invite(owner, "RECIPIENT");
        business.lead(Duration.ofDays(30));
        try {
            assertThat(unanswered.erase()).isZero();
            pass(Duration.ofDays(14));
            business.lead(Duration.ofDays(-30));
            assertThat(unanswered.erase()).isEqualTo(1);
        } finally {
            business.lead(Duration.ZERO);
        }
    }

    @Test
    void oneFailedDeletionDoesNotStopTheOthers() {
        invite(owner, "RECIPIENT");
        UUID failing = personId(owner);
        clock.tick(Duration.ofMinutes(1));
        OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        invite(second, "RECIPIENT");
        clock.tick(Duration.ofDays(14));
        jdbc.sql("create function refuse() returns trigger language plpgsql as "
                + "'begin raise exception ''refused''; end'").update();
        jdbc.sql("create trigger refuse before update on person for each row when (old.id = '" + failing
                + "') execute function refuse()").update();
        try {
            assertThat(unanswered.erase()).as("the first one failed").isEqualTo(1);
        } finally {
            jdbc.sql("drop trigger refuse on person").update();
            jdbc.sql("drop function refuse()").update();
        }
        assertThat(unanswered.erase()).as("the next run tries again").isEqualTo(1);
    }

    @Test
    void theOwnersRemovalForgetsTheTelegramAccountUnlessAnotherOwnerNeedsIt() {
        bind(owner, invite(owner, "RECIPIENT"));
        OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        bind(second, invite(second, "RECIPIENT"));
        owner.expect(204, "DELETE", "/api/v1/persons/" + personId(owner), null);
        assertThat(contacts()).as("bound to the invitation of the second owner").isEqualTo(1);
        second.expect(204, "DELETE", "/api/v1/persons/" + personId(second), null);
        assertThat(contacts()).isZero();
    }

    /** The deletion found the invitation, then a resend that already held the owner lock gave it a new term. */
    @Test
    void aDeletionThatWaitedForAResendLeavesTheNewTermAlone() throws Exception {
        invite(owner, "RECIPIENT");
        UUID personId = personId(owner);
        pass(Duration.ofDays(14));
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Integer> erased = transaction.execute(status -> {
                jdbc.sql("select id from owner where id = ? for update").param(owner.owner().id()).query(UUID.class)
                        .single();
                Future<Integer> waiting = pool.submit(unanswered::erase);
                awaitALockWait();
                jdbc.sql("update person set invitation_expires_at = invitation_expires_at + interval '14 days' "
                        + "where id = ?").param(personId).update();
                return waiting;
            });
            assertThat(erased.get()).isZero();
        }
        assertThat(listed(owner).path("name").asString()).isEqualTo(name);
    }

    private void awaitALockWait() {
        for (int attempt = 0; attempt < 200; attempt++) {
            if (jdbc.sql("select exists (select 1 from pg_stat_activity where wait_event_type = 'Lock')")
                    .query(Boolean.class).single()) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError("the deletion never waited for the owner lock");
    }

    /** The deletion and the owner's or person's action at one moment: either order is fine, a mixture is not. */
    @Test
    void theDeletionRacesWithAResendAnEditARemovalAndANewBinding() throws Exception {
        for (int round = 0; round < 6; round++) {
            newOwnerAndPerson();
            String token = invite(owner, "RECIPIENT");
            bind(owner, token);
            UUID personId = personId(owner);
            clock.tick(Duration.ofDays(14));
            owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
            OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
            String other = invite(second, "RECIPIENT");
            start(other);
            String path = "/api/v1/persons/" + personId;
            List<Callable<Integer>> actions = List.of(
                    () -> TestHttp.send("POST", url(path + "/resend"), null, owner.owner().headers()).statusCode(),
                    () -> TestHttp.send("PATCH", url(path), "{\"name\":\"" + name + "\"}", owner.owner().headers())
                            .statusCode(),
                    () -> TestHttp.send("DELETE", url(path), null, owner.owner().headers()).statusCode());
            Callable<Integer> action = actions.get(round % actions.size());
            try (ExecutorService pool = Executors.newFixedThreadPool(3)) {
                Future<Integer> erased = pool.submit(unanswered::erase);
                Future<Integer> answered = pool.submit(action);
                Future<?> bound = pool.submit(() -> contact(phone));
                erased.get();
                bound.get();
                assertThat(answered.get()).as("round " + round).isIn(200, 201, 204, 409);
                boolean resent = answered.get() == 201;
                assertThat(jdbc.sql("select count(*) from person where id = ? and name is not null").param(personId)
                        .query(Integer.class).single()).isEqualTo(resent ? 1 : 0);
            }
            assertThat(jdbc.sql("select c.telegram_user_id from person p join contact c on c.id = p.contact_id"
                    + " where p.owner_id = ?").param(second.owner().id()).query(Long.class).single())
                    .as("the other owner's invitation is bound").isEqualTo(person);
        }
    }

    @Test
    void everyColumnThatCanHoldTextIsClassified() {
        Set<String> columns = new TreeSet<>(jdbc.sql("""
                select table_name || '.' || column_name from information_schema.columns
                 where table_schema = 'public' and table_name <> 'flyway_schema_history'
                   and data_type not in ('uuid', 'timestamp with time zone', 'integer', 'bigint', 'boolean')""")
                .query(String.class).list());
        Set<String> classified = new TreeSet<>(INVITED_PERSON);
        classified.addAll(OTHER);
        assertThat(columns).as("a new column must be added to INVITED_PERSON, and then PersonRepository.erase must "
                + "empty it, or to OTHER").isEqualTo(classified);
    }

    // Helpers

    /** Every column of the database, of any type, that holds one of the values somewhere in its text form. */
    private List<String> columnsHolding(String... values) {
        List<String> found = new ArrayList<>();
        List<Map<String, Object>> columns = jdbc.sql("""
                select table_name, column_name from information_schema.columns where table_schema = 'public'""")
                .query().listOfRows();
        for (Map<String, Object> column : columns) {
            for (String value : values) {
                if (jdbc.sql("select exists (select 1 from " + column.get("table_name") + " where strpos("
                        + column.get("column_name") + "::text, ?) > 0)").param(value).query(Boolean.class).single()) {
                    found.add(column.get("table_name") + "." + column.get("column_name"));
                }
            }
        }
        return found;
    }

    private void pass(Duration time) {
        clock.tick(time);
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
    }

    private int contacts() {
        return jdbc.sql("select count(*) from contact where telegram_user_id = ?").param(person).query(Integer.class)
                .single();
    }

    private String invite(OwnerClient by, String roles) {
        String link = by.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + roles + "\"],\"name\":\"" + name
                + "\",\"phone\":\"" + phone + "\"}").path("botLink").asString();
        return link.substring(link.indexOf("start=inv_") + "start=inv_".length());
    }

    private UUID personId(OwnerClient of) {
        return UUID.fromString(listed(of).path("id").asString());
    }

    private static JsonNode listed(OwnerClient of) {
        JsonNode list = of.expect(200, "GET", "/api/v1/persons", null);
        assertThat(list).hasSize(1);
        return list.get(0);
    }

    private void bind(OwnerClient of, String token) {
        start(token);
        contact(phone);
        assertThat(jdbc.sql("select count(*) from person where owner_id = ? and contact_id is not null")
                .param(of.owner().id()).query(Integer.class).single()).isEqualTo(1);
    }

    private void start(String token) {
        bot.handle(update("\"text\":\"/start inv_" + token + "\""));
    }

    private void contact(String number) {
        bot.handle(update("\"contact\":{\"phone_number\":\"" + number + "\",\"first_name\":\"A\",\"user_id\":" + person
                + "}"));
    }

    private Update update(String content) {
        return JSON.readValue("""
                {"update_id":1,"message":{"message_id":1,"date":1,"chat":{"id":%d,"type":"private"},
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"ru"},%s}}"""
                .formatted(person, person, content), Update.class);
    }

    private String url(String path) {
        return "http://127.0.0.1:" + port + path;
    }

    private void mini(long telegramUserId, String method, String path, @Nullable String json, int status,
            @Nullable String code) {
        HttpResponse<String> response = TestHttp.send(method, url(path), json, InitDataAuthenticator.HEADER,
                TestInitData.of(telegramUserId, clock.now()));
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), path, response);
        if (code != null) {
            TestHttp.problem(response, status, code);
        } else {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        }
    }

    private static String b64(int length) {
        return Base64.getEncoder().encodeToString(TestOwners.bytes(length));
    }
}
