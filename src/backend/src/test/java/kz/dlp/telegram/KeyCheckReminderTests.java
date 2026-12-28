package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestHttp;
import kz.dlp.TestInitData;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.trust.KeyCheckReminders;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import tools.jackson.databind.JsonNode;

/**
 * The regular key check (FR-CRY-10, FR-TRU-07): one request after 180 days, one reminder after 7 more, one notice to
 * the owners after 7 more, then silence until the next period. The periodic job is off in tests; they call
 * {@link KeyCheckReminders#send()} themselves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class KeyCheckReminderTests {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    KeyCheckReminders reminders;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    @Autowired
    MessageQueue messages;

    @Autowired
    HikariDataSource pool;

    UUID alexei;
    UUID dana;
    long person;
    String phone;
    Ed25519PrivateKeyParameters key;

    /** Noon in Kazakhstan; the people of other tests have no key any more, so nothing is due for them. */
    @BeforeEach
    void twoOwnersAndAPersonWithAKeyRegisteredNow() {
        jdbc.sql("update contact set public_key = null").update();
        waitUntil(clock.now().plus(Duration.ofDays(1)), 12);
        alexei = TestOwners.create(jdbc, clock.now(), "Алексей").id();
        dana = TestOwners.create(jdbc, clock.now(), "Дана").id();
        person = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        phone = "+7706" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        key = new Ed25519PrivateKeyParameters(RANDOM);
        UUID contact = contact(person, key, "ru");
        link(alexei, contact, phone);
        link(dana, contact, phone);
        clear();
    }

    @AfterEach
    void telegramWorks() {
        telegram.accepting = true;
        telegram.gate = null;
        telegram.failingChat = null;
    }

    @Test
    void aRequestAReminderAndANoticeToEveryOwnerThenSilenceForTheRestOfThePeriod() {
        pass(179);
        assertThat(telegram.sent).as("a day too early").isEmpty();

        pass(1);
        SendMessage request = only();
        assertThat(request.getChatId()).isEqualTo(Long.toString(person));
        assertThat(request.getText()).startsWith("MURA: пора проверить ключ.").doesNotContain("Алексей", "Дана", phone);
        InlineKeyboardButton button = ((InlineKeyboardMarkup) request.getReplyMarkup()).getKeyboard().getFirst()
                .getFirst();
        assertThat(button.getText()).isEqualTo("Проверить ключ");
        assertThat(button.getWebApp().getUrl()).isEqualTo("https://stand.example.kz/mini?key-check=1");

        pass(6);
        assertThat(telegram.sent).isEmpty();
        pass(1);
        assertThat(only().getText()).startsWith("MURA: напоминаем о проверке ключа.");
        assertThat(emails.sent).isEmpty();

        pass(6);
        assertThat(emails.sent).isEmpty();
        pass(1);
        assertThat(telegram.sent).as("no second reminder").isEmpty();
        for (UUID owner : List.of(alexei, dana)) {
            List<EmailMessage> notices = emails.to("owner-" + owner + "@example.kz");
            assertThat(notices).hasSize(1);
            assertThat(notices.getFirst().subject()).isEqualTo("MURA: ключ давно не проверялся");
            assertThat(notices.getFirst().text()).contains("«Айгерим»").doesNotContain(phone);
        }
        emails.sent.clear();

        for (int day = 0; day < 165; day += 15) {
            pass(15);
        }
        assertThat(telegram.sent).as("180 days after the first request, not before").isEmpty();
        assertThat(emails.sent).isEmpty();
        pass(1);
        assertThat(only().getText()).startsWith("MURA: пора проверить ключ.");
        pass(7);
        assertThat(only().getText()).startsWith("MURA: напоминаем");
        pass(7);
        assertThat(emails.sent).as("once in every period").hasSize(2);
    }

    @Test
    void aCheckThatSucceededMeanwhileMovesTheRequest() {
        pass(100);
        check(key, 204);
        pass(80);
        assertThat(telegram.sent).as("180 days after the registration").isEmpty();
        pass(100);
        only();
    }

    @Test
    void aCheckAfterTheRequestStopsTheReminderAndTheNotice() {
        pass(180);
        only();
        pass(3);
        check(key, 204);
        pass(4);
        pass(7);
        pass(7);
        assertThat(telegram.sent).isEmpty();
        assertThat(emails.sent).isEmpty();
        pass(180 - 18 - 1);
        assertThat(telegram.sent).isEmpty();
        pass(1);
        only();
    }

    @Test
    void aFailedCheckIsAReactionAndItsOwnNoticeIsEnough() {
        pass(180);
        only();
        check(new Ed25519PrivateKeyParameters(RANDOM), 422);
        assertThat(emails.sent).hasSize(2);
        emails.sent.clear();
        pass(7);
        pass(7);
        assertThat(telegram.sent).isEmpty();
        assertThat(emails.sent).isEmpty();
    }

    @Test
    void nothingIsSentWithoutACurrentKeyOrAnAcceptedOwner() {
        long lost = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        UUID lostContact = contact(lost, new Ed25519PrivateKeyParameters(RANDOM), "ru");
        link(alexei, lostContact, "+77060000001");
        jdbc.sql("update contact set key_lost = true where id = ?").param(lostContact).update();
        contact(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), new Ed25519PrivateKeyParameters(RANDOM), "ru");
        pass(180);
        assertThat(only().getChatId()).isEqualTo(Long.toString(person));
    }

    @Test
    void messagesGoOnlyDuringTheDayInKazakhstan() {
        clock.tick(Duration.ofDays(180));
        for (int hour : new int[] {18, 23, 3, 9}) {
            waitUntil(clock.now(), hour);
            reminders.send();
            assertThat(telegram.sent).as("at " + hour).isEmpty();
        }
        waitUntil(clock.now(), 10);
        reminders.send();
        only();
    }

    @Test
    void aBlockedBotGetsTheSmsAndIsNotCalledAgainBeforeTheNextStep() {
        long emulator = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        jdbc.sql("insert into sms_emulator_number (phone, telegram_user_id, subscribed_at) values (?, ?, ?)")
                .params(phone, emulator, utc(clock.now())).update();
        long second = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        link(alexei, contact(second, new Ed25519PrivateKeyParameters(RANDOM), "kk"), "+77060000002");
        telegram.accepting = false;
        pass(180);
        assertThat(telegram.sent).extracting(SendMessage::getChatId).as("the other person is asked too")
                .containsExactlyInAnyOrder(Long.toString(person), Long.toString(second));
        assertThat(telegram.sent).anySatisfy(message -> assertThat(message.getText())
                .startsWith("MURA: кілтті тексеретін уақыт келді."));
        assertThat(sms.sent).hasSize(1);
        assertThat(sms.sent.getFirst().getText()).contains("MURA: пора проверить ключ.",
                "https://t.me/example_test_bot");
        clear();
        for (int hour = 0; hour < 5; hour++) {
            clock.tick(Duration.ofHours(1));
            reminders.send();
        }
        assertThat(telegram.sent).as("no loop").isEmpty();
        assertThat(sms.sent).isEmpty();
    }

    /** All runs have read the person as due and wait for the row: only the first to get it may send. */
    @Test
    void runsAtOnceSendOneMessage() throws Exception {
        waitUntil(clock.now().plus(Duration.ofDays(180)), 12);
        runWhileTheRowIsLocked(4, () -> { });
        only();
    }

    @Test
    void aCheckThatSucceedsWhileTheMessageIsPreparedStopsIt() throws Exception {
        waitUntil(clock.now().plus(Duration.ofDays(180)), 12);
        runWhileTheRowIsLocked(1, () -> jdbc.sql("update contact set key_checked_at = ? where telegram_user_id = ?")
                .params(utc(clock.now()), person).update());
        assertThat(telegram.sent).isEmpty();
    }

    /** A loss report and a new key lock the owners, then the contact; the notice to the owners does the same. */
    @Test
    void theNoticeToTheOwnersAndAChangeOfTheKeyDoNotBlockEachOther() throws Exception {
        pass(180);
        pass(7);
        clear();
        waitUntil(clock.now().plus(Duration.ofDays(7)), 12);
        try (ExecutorService runs = Executors.newFixedThreadPool(2)) {
            Future<?> run = transaction.execute(status -> {
                jdbc.sql("select id from owner where id in (?, ?) order by id for update").params(alexei, dana)
                        .query(UUID.class).list();
                Future<?> started = runs.submit(reminders::send);
                awaitBlocked(runs, 1);
                jdbc.sql("select id from contact where telegram_user_id = ? for update").param(person)
                        .query(UUID.class).single();
                return started;
            });
            run.get(20, TimeUnit.SECONDS);
        }
        Settled.await(messages);
        for (UUID owner : List.of(alexei, dana)) {
            assertThat(emails.to("owner-" + owner + "@example.kz")).hasSize(1);
        }
    }

    private void runWhileTheRowIsLocked(int runs, Runnable change) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(runs + 1)) {
            List<Future<?>> done = new ArrayList<>();
            transaction.executeWithoutResult(status -> {
                jdbc.sql("select id from contact where telegram_user_id = ? for update").param(person).query().singleRow();
                for (int i = 0; i < runs; i++) {
                    done.add(pool.submit(reminders::send));
                }
                awaitBlocked(pool, runs);
                change.run();
            });
            for (Future<?> run : done) {
                run.get();
            }
        }
    }

    @Test
    void anOwnerWithALinkedTelegramReadsTheNoticeThereToo() {
        long owner = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, ?)")
                .params(alexei, owner, utc(clock.now())).update();
        pass(180);
        pass(7);
        clear();
        pass(7);
        assertThat(emails.sent).hasSize(2);
        SendMessage notice = only();
        assertThat(notice.getChatId()).isEqualTo(Long.toString(owner));
        assertThat(notice.getText()).startsWith("MURA: ключ давно не проверялся").contains("«Айгерим»");
    }

    /** The time of a failure that told nobody, because the owners were told of another one that day. */
    @Test
    void aFailedCheckWithinADayOfAnEarlierFailureIsAReactionToo() {
        clock.tick(Duration.ofDays(179).plusHours(12));
        check(new Ed25519PrivateKeyParameters(RANDOM), 422);
        clear();
        clock.tick(Duration.ofHours(24));
        waitUntil(clock.now(), 12);
        reminders.send();
        only();
        jdbc.sql("update contact set key_check_notified_at = ? where telegram_user_id = ?")
                .params(utc(clock.now().minus(Duration.ofHours(12))), person).update();
        check(new Ed25519PrivateKeyParameters(RANDOM), 422);
        assertThat(emails.sent).as("told of the earlier failure").isEmpty();
        pass(7);
        assertThat(telegram.sent).isEmpty();
        pass(7);
        assertThat(emails.sent).isEmpty();
    }

    @Test
    void anOwnerWhosePersonAcceptedAfterTheRequestIsNotTold() {
        pass(180);
        pass(7);
        clear();
        clock.tick(Duration.ofDays(5));
        UUID contact = jdbc.sql("select id from contact where telegram_user_id = ?").param(person).query(UUID.class)
                .single();
        UUID late = TestOwners.create(jdbc, clock.now(), "Поздний").id();
        link(late, contact, phone);
        // Invited before the request, accepted after it.
        UUID invitedEarly = TestOwners.create(jdbc, clock.now(), "Ранний").id();
        link(invitedEarly, contact, phone);
        jdbc.sql("update person set created_at = ?, accepted_at = ? where owner_id = ?")
                .params(utc(clock.now().minus(Duration.ofDays(13))), utc(clock.now()), invitedEarly).update();
        pass(2);
        assertThat(emails.to("owner-" + late + "@example.kz")).isEmpty();
        assertThat(emails.to("owner-" + invitedEarly + "@example.kz")).isEmpty();
        assertThat(emails.sent).as("the two owners of before").hasSize(2);
    }

    @Test
    void onePersonsFailureDoesNotStopTheOthers() {
        for (int i = 0; i < 3; i++) {
            link(alexei, contact(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                    new Ed25519PrivateKeyParameters(RANDOM), "ru"), "+7706000001" + i);
        }
        telegram.failingChat = jdbc.sql("select telegram_user_id from contact where public_key is not null "
                + "order by id limit 1")
                .query(String.class).single();
        pass(180);
        assertThat(telegram.sent).as("the first one failed").hasSize(4);
    }

    @Test
    void aNewKeyAfterALossStartsANewPeriod() {
        clock.tick(Duration.ofDays(200));
        assertThat(mini("POST", "/key/lost", null).statusCode()).isEqualTo(204);
        assertThat(mini("PUT", "/key", "{\"publicKey\":\"" + Base64.getEncoder().encodeToString(
                new Ed25519PrivateKeyParameters(RANDOM).generatePublicKey().getEncoded()) + "\"}").statusCode())
                .isEqualTo(200);
        Settled.await(messages);
        clear();
        pass(0);
        pass(179);
        assertThat(telegram.sent).isEmpty();
        pass(1);
        only();
    }

    @Test
    void aSlowTelegramHoldsNeitherTheRequestNorAConnection() throws Exception {
        for (UUID owner : List.of(alexei, dana)) {
            jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, ?)")
                    .params(owner, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), utc(clock.now())).update();
        }
        CountDownLatch gate = new CountDownLatch(1);
        telegram.gate = gate;
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            Future<Integer> lost = requests.submit(() -> mini("POST", "/key/lost", null).statusCode());
            try {
                assertThat(lost.get(5, TimeUnit.SECONDS)).isEqualTo(204);
                for (int i = 0; i < 300 && telegram.sent.size() < 2; i++) {
                    Thread.sleep(10);
                }
                assertThat(telegram.sent).as("both are being sent").hasSize(2);
                // Other messages take a connection for milliseconds; one held by the slow sending stays until the gate opens.
                for (int i = 0; i < 100 && pool.getHikariPoolMXBean().getActiveConnections() > 0; i++) {
                    Thread.sleep(10);
                }
                assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
            } finally {
                gate.countDown();
            }
        }
        Settled.await(messages);
    }

    // Helpers

    /** In a session of its own: within a transaction the list of sessions does not change. */
    private void awaitBlocked(ExecutorService pool, int count) {
        try {
            pool.submit(() -> {
                BlockedSessions.await(jdbc, count);
                return null;
            }).get();
        } catch (InterruptedException | ExecutionException failed) {
            throw new IllegalStateException(failed);
        }
    }

    /** Whole days later, at the same hour, the job runs. */
    private void pass(int days) {
        clock.tick(Duration.ofDays(days));
        reminders.send();
        Settled.await(messages);
    }

    private void waitUntil(Instant from, int hour) {
        Instant at = from.atZone(ALMATY).with(LocalTime.of(hour, 0)).toInstant();
        while (at.isBefore(clock.now())) {
            at = at.plus(Duration.ofDays(1));
        }
        clock.tick(Duration.between(clock.now(), at));
    }

    private UUID contact(long telegramUserId, Ed25519PrivateKeyParameters privateKey, String language) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into contact (id, telegram_user_id, public_key, key_registered_at, language, created_at)
                values (?, ?, ?, ?, ?, ?)""")
                .params(id, telegramUserId, privateKey.generatePublicKey().getEncoded(), utc(clock.now()), language,
                        utc(clock.now().minus(Duration.ofDays(3)))).update();
        return id;
    }

    private void link(UUID ownerId, UUID contactId, String number) {
        jdbc.sql("""
                insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation, contact_id,
                                    invitation_expires_at, created_at)
                values (?, ?, 'Айгерим', ?, true, false, 'ACCEPTED', ?, ?, ?)""")
                .params(UUID.randomUUID(), ownerId, number, contactId, utc(clock.now()), utc(clock.now())).update();
    }

    /** The Mini App answers a challenge with this key. */
    private void check(Ed25519PrivateKeyParameters privateKey, int status) {
        JsonNode issued = TestHttp.json(mini("GET", null));
        byte[] challenge = Base64.getDecoder().decode(issued.path("challenge").asString());
        byte[] domain = "dl/v1/key-check".getBytes(StandardCharsets.UTF_8);
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, privateKey);
        signer.update(domain, 0, domain.length);
        signer.update((byte) 0);
        signer.update(challenge, 0, challenge.length);
        String body = "{\"challenge\":\"" + issued.path("challenge").asString() + "\",\"signature\":\""
                + Base64.getEncoder().encodeToString(signer.generateSignature()) + "\"}";
        assertThat(mini("POST", body).statusCode()).isEqualTo(status);
        Settled.await(messages);
    }

    private java.net.http.HttpResponse<String> mini(String method, @Nullable String body) {
        return mini(method, "/key-check", body);
    }

    private java.net.http.HttpResponse<String> mini(String method, String path, @Nullable String body) {
        return TestHttp.send(method, "http://127.0.0.1:" + port + "/api/v1/mini" + path, body,
                InitDataAuthenticator.HEADER, TestInitData.of(person, clock.now()));
    }

    private SendMessage only() {
        assertThat(telegram.sent).hasSize(1);
        SendMessage message = telegram.sent.getFirst();
        clear();
        return message;
    }

    private void clear() {
        telegram.sent.clear();
        sms.sent.clear();
        emails.sent.clear();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
