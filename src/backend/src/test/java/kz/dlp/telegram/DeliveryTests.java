package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.atlassian.oai.validator.model.Request;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.auth.AuthKeyHasher;
import kz.dlp.notifications.Channel;
import kz.dlp.notifications.Content;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.notifications.Outbox;
import kz.dlp.notifications.StoredTexts;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.trust.PersonKeys;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import tools.jackson.databind.JsonNode;

/**
 * Delivery attempts and retries (FR-NOT-12, FR-NOT-13, FR-NOT-14, NFR-REL-02) with the scenarios NR-01, NR-04, NR-05
 * and NR-06 of section 13.5. The worker's jobs do not run in tests: {@link #work} is one run of all three, and the
 * tests move the clock.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class DeliveryTests {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final DeliveryResult TIMEOUT = DeliveryResult.transientFailure(DeliveryResult.Category.TIMEOUT);
    private static final Duration MINUTE = Duration.ofMinutes(1);

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    DueEventProcessor dueEvents;

    @Autowired
    AuthKeyHasher hasher;

    @Autowired
    Outbox outbox;

    @Autowired
    MessageQueue messages;

    @Autowired
    ApplicationContext context;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    @Autowired
    PersonKeys personKeys;

    @Autowired
    OwnerLock ownerLock;

    @Autowired
    TransactionTemplate transaction;

    OwnerClient owner;
    byte[] authKey;
    UUID trusted;
    UUID recipient;

    @BeforeEach
    void anOwner() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("delete from confirmation_request").update();
        jdbc.sql("delete from delivery").update();
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        authKey = TestOwners.bytes(32);
        jdbc.sql("update owner set auth_key_hash = ? where id = ?").params(hasher.hash(authKey), id()).update();
        channelsWork();
    }

    @AfterEach
    void channelsWork() {
        // An open invitation of this test would expire in a test of the retention, which shares the database.
        jdbc.sql("delete from person where owner_id = ? and invitation = 'SENT'").param(id()).update();
        telegram.accepting = true;
        telegram.answer = null;
        telegram.sent.clear();
        sms.answer = null;
        sms.gate = null;
        sms.stopping = false;
        sms.sent.clear();
        emails.accepting = true;
        emails.answer = null;
        emails.sent.clear();
    }

    // The schedule

    /** NR-01: SMS answers with a timeout, Telegram works. */
    @Test
    void aFailingChannelIsTriedFourTimesAndDelaysNothing() {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);

        assertThat(telegram.sent).hasSize(1);
        JsonNode state = activation();
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("deliveryFault").asBoolean()).as("one channel is enough").isFalse();
        for (long second : new long[] {59, 60, 299, 300, 899, 900, 901, 7_200}) {
            workAt(scheduled.plusSeconds(second));
        }

        assertThat(attempts("CHECK_IN", Channel.SMS, scheduled)).containsExactly("1 at 0: TRANSIENT TIMEOUT",
                "2 at 60: TRANSIENT TIMEOUT", "3 at 300: TRANSIENT TIMEOUT", "4 at 900: TRANSIENT TIMEOUT");
        assertThat(attempts("CHECK_IN", Channel.TELEGRAM, scheduled)).containsExactly("1 at 0: ACCEPTED null");
        assertThat(sms.sent).hasSize(4).extracting(SendMessage::getText).as("the same message with the same link")
                .containsOnly(sms.sent.getFirst().getText());
        assertThat(telegram.sent).hasSize(1);
        assertThat(jdbc.sql("select count(distinct message_id) from delivery where owner_id = ?").param(id())
                .query(Integer.class).single()).as("one logical message").isEqualTo(1);
        assertThat(statuses("CHECK_IN")).containsExactlyInAnyOrder("TELEGRAM ACCEPTED", "SMS FAILED");
        assertThat(history("CHECK_IN_SENT")).containsExactlyInAnyOrder("TELEGRAM 1 ACCEPTED", "SMS 1 FAILED",
                "SMS 2 FAILED", "SMS 3 FAILED", "SMS 4 FAILED");
        assertThat(instant(activation(), "nextCheckInAt")).as("the late failures move nothing")
                .isEqualTo(scheduled.plus(Duration.ofDays(2)));
    }

    @Test
    void theProvidersWaitingTimeIsRespected() {
        arm("TELEGRAM");
        telegram.answer = DeliveryResult.rateLimited(Duration.ofMinutes(10));
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        telegram.answer = TIMEOUT;
        workAt(scheduled.plus(Duration.ofMinutes(9)));
        assertThat(telegram.sent).as("not before the time that Telegram asked for").hasSize(1);
        workAt(scheduled.plus(Duration.ofMinutes(10)));
        workAt(scheduled.plus(Duration.ofMinutes(10)).plusSeconds(59));
        assertThat(telegram.sent).as("the retry of minute 5 does not follow at once").hasSize(2);
        workAt(scheduled.plus(Duration.ofMinutes(11)));
        workAt(scheduled.plus(Duration.ofMinutes(15)));

        assertThat(attempts("CHECK_IN", Channel.TELEGRAM, scheduled)).containsExactly(
                "1 at 0: TRANSIENT RATE_LIMITED", "2 at 600: TRANSIENT TIMEOUT", "3 at 660: TRANSIENT TIMEOUT",
                "4 at 900: TRANSIENT TIMEOUT");
    }

    @Test
    void aPermanentFailureIsNotRepeated() {
        arm("TELEGRAM", "SMS");
        telegram.accepting = false;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        workAt(scheduled.plus(Duration.ofHours(1)));

        assertThat(telegram.sent).hasSize(1);
        assertThat(attempts("CHECK_IN", Channel.TELEGRAM, scheduled)).containsExactly("1 at 0: PERMANENT BLOCKED");
        assertThat(statuses("CHECK_IN")).containsExactlyInAnyOrder("TELEGRAM FAILED", "SMS ACCEPTED");
        assertThat(activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
    }

    // A restart and several workers

    /** NR-04: the server restarts between two attempts. */
    @Test
    void aFreshWorkerContinuesWhereTheOldOneStopped() {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        workAt(scheduled.plus(MINUTE));
        sms.answer = null;

        Outbox restarted = freshWorker();
        clock.tick(Duration.ofMinutes(4));
        restarted.sendDue(Channel.SMS);
        restarted.sendDue(Channel.SMS);
        workAt(scheduled.plus(Duration.ofMinutes(15)));

        assertThat(attempts("CHECK_IN", Channel.SMS, scheduled)).containsExactly("1 at 0: TRANSIENT TIMEOUT",
                "2 at 60: TRANSIENT TIMEOUT", "3 at 300: ACCEPTED null");
        assertThat(sms.sent).as("nothing twice").hasSize(3);
        assertThat(telegram.sent).as("the accepted channel is not repeated").hasSize(1);
        assertThat(freshSmsToken()).as("the link of the retry works").isEqualTo(200);
    }

    @Test
    void anAttemptThatTheRestartCutOffCountsAndTheNextOneFollows() {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        sms.stopping = true;
        clock.tick(MINUTE);
        try {
            outbox.sendDue(Channel.SMS);
        } catch (Error stopped) {
            assertThat(stopped).hasMessage("the server stopped");
        }
        assertThat(attempts("CHECK_IN", Channel.SMS, scheduled)).last().isEqualTo("2 at 60: STARTED null");
        sms.answer = null;
        Outbox restarted = freshWorker();
        clock.tick(Duration.ofMinutes(3).minusSeconds(1));
        restarted.sendDue(Channel.SMS);
        assertThat(sms.sent).as("another worker may still be sending it").hasSize(2);
        clock.tick(Duration.ofSeconds(1));
        restarted.sendDue(Channel.SMS);

        assertThat(attempts("CHECK_IN", Channel.SMS, scheduled)).containsExactly("1 at 0: TRANSIENT TIMEOUT",
                "2 at 60: UNKNOWN null", "3 at 240: ACCEPTED null");
    }

    @Test
    void aStoredMessageThatNobodySentIsSentByTheWorker() {
        activation();
        Message message = Message.toOwner("CHECKS_STOPPED", id());
        outbox.store(message, List.of(Content.email("Тема", "Текст")));
        work();
        assertThat(emails.sent).as("its own sender has a minute").isEmpty();
        clock.tick(MINUTE);
        work();
        work();

        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.getFirst().subject()).isEqualTo("Тема");
        assertThat(emails.sent.getFirst().text()).isEqualTo("Текст");
    }

    @Test
    void twoWorkersNeverSendTheSameAttempt() throws Exception {
        arm("TELEGRAM", "SMS");
        String phone = jdbc.sql("select phone from owner_phone where owner_id = ?").param(id()).query(String.class)
                .single();
        assertThat(phone).isNotNull();
        activation();
        for (int i = 0; i < 20; i++) {
            outbox.store(Message.toOwner("CHECKS_STOPPED", id()).about(null, null, UUID.randomUUID()),
                    List.of(Content.sms("Текст " + i)));
        }
        jdbc.sql("update activation_process set state = 'NOT_ARMED', due_event = null, due_at = null where owner_id = ?")
                .param(id()).update();
        clock.tick(MINUTE);
        Outbox second = freshWorker();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Callable<Object>> runs = List.of(Executors.callable(() -> outbox.sendDue(Channel.SMS)),
                    Executors.callable(() -> second.sendDue(Channel.SMS)));
            for (Future<Object> run : pool.invokeAll(runs)) {
                run.get();
            }
        }

        assertThat(sms.sent).extracting(SendMessage::getText).hasSize(20).doesNotHaveDuplicates();
        assertThat(jdbc.sql("select count(*) from delivery_attempt a join delivery d on d.id = a.delivery_id"
                + " where d.owner_id = ? and d.kind = 'CHECKS_STOPPED'").param(id()).query(Integer.class).single())
                .isEqualTo(20);
    }

    // The guards of the process (FR-NOT-13, FR-NOT-14)

    /** NR-06: every channel failed; a retry that succeeds starts the full answer window. */
    @Test
    void aStepCountsAsSentFromTheRetryThatAChannelAccepted() {
        arm("TELEGRAM");
        telegram.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        JsonNode state = activation();
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(scheduled.plus(Duration.ofDays(1)));
        workAt(scheduled.plus(MINUTE));
        telegram.answer = null;
        workAt(scheduled.plus(Duration.ofMinutes(5)));

        state = activation();
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("stage").asString()).isEqualTo("SCHEDULED");
        assertThat(state.path("deliveryFault").asBoolean()).isFalse();
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(scheduled.plus(Duration.ofDays(2)));

        // The final check-in: one hour from the retry, not from the failed attempt.
        moveTo(scheduled.plus(Duration.ofDays(2)));
        telegram.answer = TIMEOUT;
        Instant last = scheduled.plus(Duration.ofDays(3));
        moveTo(last);
        assertThat(activation().path("stage").asString()).as("not sent yet").isEqualTo("REPEATED");
        telegram.answer = null;
        workAt(last.plus(MINUTE));
        assertThat(activation().path("stage").asString()).isEqualTo("FINAL");
        assertThat(dueAt()).isEqualTo(last.plus(MINUTE).plus(Duration.ofHours(1)));
        moveTo(last.plus(Duration.ofHours(1)).plusSeconds(59));
        assertThat(activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        moveTo(last.plus(Duration.ofHours(1)).plus(MINUTE));
        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    @Test
    void whenEveryRetryFailsTheStepWaitsForTheNextCheckInTime() {
        arm("TELEGRAM", "SMS");
        telegram.answer = TIMEOUT;
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        for (int minute = 1; minute < 120; minute++) {
            workAt(scheduled.plus(Duration.ofMinutes(minute)));
        }
        assertThat(telegram.sent).hasSize(4);
        assertThat(sms.sent).hasSize(4);
        JsonNode state = activation();
        assertThat(state.path("state").asString()).as("a failed delivery is not silence").isEqualTo("ACTIVE");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();

        telegram.answer = null;
        sms.answer = null;
        moveTo(scheduled.plus(Duration.ofDays(1)));
        assertThat(activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(telegram.sent).hasSize(5);
    }

    // The warning by email while no check-in channel works (FR-NOT-13)

    @Test
    void theOwnerIsWarnedByEmailWhenTheLastRetryOfEveryChannelFailed() {
        arm("TELEGRAM", "SMS");
        emails.sent.clear();
        telegram.answer = TIMEOUT;
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        workAt(scheduled.plus(MINUTE));
        telegram.answer = DeliveryResult.permanentFailure(DeliveryResult.Category.BLOCKED);
        workAt(scheduled.plus(Duration.ofMinutes(5)));
        Settled.await(messages);
        assertThat(emails.sent).as("SMS still has an attempt").isEmpty();
        workAt(scheduled.plus(Duration.ofMinutes(15)));
        Settled.await(messages);

        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.getFirst().subject()).isEqualTo("MURA: проверки связи до вас не доходят");
        assertThat(emails.sent.getFirst().text()).contains("Не сработало: Telegram, SMS.", "https://stand.example.kz/",
                "доверенных лиц").doesNotContain("checkin", "#", "%");
        JsonNode state = activation();
        assertThat(state.path("state").asString()).as("the email is no check-in").isEqualTo("ACTIVE");
        assertThat(state.path("deliveryFault").asBoolean()).as("and confirms no transport").isTrue();
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(scheduled.plus(Duration.ofDays(1)));
        assertThat(history("NOTICE_SENT")).containsExactly("EMAIL 1 ACCEPTED");
    }

    /** NR-02 and E10: both channels refuse for 60 days. */
    @Test
    void theWarningIsRepeatedEverySevenDaysAndNothingFollowsTheRecovery() {
        arm("TELEGRAM", "SMS");
        emails.sent.clear();
        telegram.accepting = false;
        sms.answer = DeliveryResult.permanentFailure(DeliveryResult.Category.REJECTED);
        Instant scheduled = nextCheckIn();
        for (int day = 0; day < 60; day++) {
            moveTo(scheduled.plus(Duration.ofDays(day)));
            work();
            assertThat(emails.sent).as("day " + day).hasSize(1 + day / 7);
        }
        assertThat(activation().path("state").asString()).isEqualTo("ACTIVE");

        telegram.accepting = true;
        Instant recovery = scheduled.plus(Duration.ofDays(60));
        moveTo(recovery);
        assertThat(activation().path("deliveryFault").asBoolean()).isFalse();
        workAt(recovery.plus(Duration.ofDays(1)));
        assertThat(emails.sent).as("nothing after the recovery").hasSize(9);

        // The next step fails again two days later: a new fault, and its warning does not wait for the seven days.
        telegram.accepting = false;
        moveTo(recovery.plus(Duration.ofDays(2)));
        work();
        assertThat(emails.sent).hasSize(10);
        assertThat(activation().path("stage").asString()).isEqualTo("SCHEDULED");
    }

    @Test
    void aRetryThatSucceedsSendsNoWarning() {
        arm("TELEGRAM");
        emails.sent.clear();
        telegram.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        workAt(scheduled.plus(MINUTE));
        workAt(scheduled.plus(Duration.ofMinutes(5)));
        telegram.answer = null;
        workAt(scheduled.plus(Duration.ofMinutes(15)));
        workAt(scheduled.plus(Duration.ofHours(1)));
        assertThat(emails.sent).isEmpty();
    }

    /** The server stopped after the first attempt, so the retries of the first round never ended. */
    @Test
    void aSecondFailedRoundWarnsAlsoWhenTheRetriesOfTheFirstWereCutShort() {
        arm("TELEGRAM");
        emails.sent.clear();
        telegram.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        assertThat(emails.sent).isEmpty();
        moveTo(scheduled.plus(Duration.ofDays(1)));
        assertThat(emails.sent).hasSize(1);
    }

    @Test
    void theLastAttemptCutOffByAStopEndsTheRoundToo() {
        arm("SMS");
        emails.sent.clear();
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        workAt(scheduled.plus(MINUTE));
        workAt(scheduled.plus(Duration.ofMinutes(5)));
        clock.tick(Duration.ofMinutes(10));
        sms.stopping = true;
        try {
            outbox.sendDue(Channel.SMS);
        } catch (Error stopped) {
            assertThat(stopped).hasMessage("the server stopped");
        }
        workAt(scheduled.plus(Duration.ofMinutes(18)));
        Settled.await(messages);
        assertThat(attempts("CHECK_IN", Channel.SMS, scheduled)).last().isEqualTo("4 at 900: UNKNOWN null");
        assertThat(emails.sent).hasSize(1);
    }

    @Test
    void aWarningThatEmailDidNotTakeGoesWithTheNextFailedCheckInAndStopsWithTheFault() {
        arm("TELEGRAM");
        emails.sent.clear();
        telegram.accepting = false;
        emails.accepting = false;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        assertThat(emails.sent).as("refused").hasSize(1);
        emails.accepting = true;
        emails.answer = TIMEOUT;
        moveTo(scheduled.plus(Duration.ofDays(1)));
        assertThat(emails.sent).as("the next day, not after seven").hasSize(2);
        assertThat(payloads()).isEqualTo(1);

        emails.answer = null;
        owner.expect(200, "POST", "/api/v1/activation/check-in", null);
        assertThat(payloads()).isZero();
        workAt(scheduled.plus(Duration.ofDays(1)).plus(Duration.ofHours(1)));
        assertThat(emails.sent).as("no retry after the answer").hasSize(2);
        assertThat(statuses("CHECK_INS_FAILING")).containsExactlyInAnyOrder("EMAIL FAILED", "EMAIL DROPPED");
    }

    /** NR-05: the result of the first step's SMS arrives when the second step was sent. */
    @Test
    void aLateResultOfAnOldStepChangesNothing() throws Exception {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        sms.answer = null;
        CountDownLatch slow = new CountDownLatch(1);
        sms.gate = slow;
        clock.tick(MINUTE);
        JsonNode before;
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> late = pool.submit(() -> outbox.sendDue(Channel.SMS));
            for (int i = 0; i < 1_000 && sms.sent.size() < 2; i++) {
                Thread.sleep(10);
            }
            assertThat(sms.sent).as("the retry is under way").hasSize(2);
            sms.gate = null;
            moveTo(scheduled.plus(Duration.ofDays(2)));
            before = activation();
            slow.countDown();
            late.get(30, TimeUnit.SECONDS);
        } finally {
            slow.countDown();
        }

        assertThat(before.path("stage").asString()).isEqualTo("REPEATED");
        assertThat(activation()).isEqualTo(before);
        assertThat(history("CHECK_IN_SENT")).as("the late result is still in the history").contains("SMS 2 ACCEPTED");
        assertThat(statuses("CHECK_IN")).containsExactlyInAnyOrder("TELEGRAM ACCEPTED", "SMS DROPPED",
                "TELEGRAM ACCEPTED", "SMS ACCEPTED");
    }

    @Test
    void aRetriedWaitingNoticeStartsTheFullPeriodAgain() {
        arm("TELEGRAM");
        telegram.answer = TIMEOUT;
        emails.answer = TIMEOUT;
        Instant start = waitingWithNoticeDue(Duration.ofDays(3));
        moveTo(start);
        JsonNode state = activation();
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
        emails.answer = null;
        workAt(start.plus(MINUTE));

        assertThat(instant(activation(), "waitingPeriodEndsAt"))
                .isEqualTo(start.plus(MINUTE).plus(Duration.ofDays(7)));
        assertThat(activation().path("deliveryFault").asBoolean()).isFalse();
        assertThat(emails.sent.getFirst().text()).contains(day(start.plus(Duration.ofDays(3))));
        assertThat(emails.sent.getLast().text()).as("the retry does not name the old end")
                .contains(day(start.plus(Duration.ofDays(7)))).doesNotContain(day(start.plus(Duration.ofDays(3))));
        assertThat(dueAt()).as("the next daily notice").isEqualTo(start.plus(MINUTE).plus(Duration.ofDays(1)));

        // The second channel of the same notice does not start the period once more.
        telegram.answer = null;
        workAt(start.plus(Duration.ofMinutes(5)));
        assertThat(telegram.sent).hasSize(3);
        assertThat(instant(activation(), "waitingPeriodEndsAt"))
                .isEqualTo(start.plus(MINUTE).plus(Duration.ofDays(7)));
    }

    /** The notice at 23:50 fails, the retry after midnight is taken: it names the end that counts, to the minute. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRetriedWaitingNoticeNamesTheEndThatCounts(boolean pausedBefore) {
        arm("TELEGRAM");
        clock.tick(Duration.between(clock.now(), clock.now().atZone(ALMATY).with(LocalTime.of(23, 50)).toInstant()));
        login();
        telegram.answer = TIMEOUT;
        emails.answer = TIMEOUT;
        Instant start = waitingWithNoticeDue(Duration.ofDays(3));
        jdbc.sql("update activation_process set waiting_paused = ? where owner_id = ?").params(pausedBefore, id())
                .update();
        moveTo(start);
        workAt(start.plus(MINUTE));
        workAt(start.plus(Duration.ofMinutes(5)));
        emails.answer = null;
        workAt(start.plus(Duration.ofMinutes(15)));

        Instant end = instant(activation(), "waitingPeriodEndsAt");
        assertThat(end).isEqualTo(start.plus(Duration.ofMinutes(15)).plus(Duration.ofDays(7)));
        assertThat(emails.sent.getLast().text()).contains(minute(end));
    }

    /** Telegram takes the same notice four minutes after the email: it names the end that already counts. */
    @Test
    void theOtherChannelOfAWaitingNoticeNamesTheSameEnd() {
        arm("TELEGRAM");
        telegram.answer = TIMEOUT;
        emails.answer = TIMEOUT;
        Instant start = waitingWithNoticeDue(Duration.ofDays(3));
        moveTo(start);
        emails.answer = null;
        workAt(start.plus(MINUTE));
        telegram.answer = null;
        workAt(start.plus(Duration.ofMinutes(5)));

        Instant end = instant(activation(), "waitingPeriodEndsAt");
        assertThat(end).isEqualTo(start.plus(MINUTE).plus(Duration.ofDays(7)));
        assertThat(emails.sent.getLast().text()).contains(minute(end));
        assertThat(telegram.sent.getLast().getText()).contains(minute(end));
    }

    // The server was down (section 13.4) while a message waited for its retry

    /**
     * The backup was made while the final check-in waited for its retries, and the answer that came after it is lost. No
     * old copy goes out, the link that the owner has still answers, and the step is sent again at its next time.
     */
    @Test
    void afterARestoreTheOldFinalCheckInIsNotRepeated() throws IOException {
        arm("TELEGRAM", "SMS");
        Instant last = upToTheFinalCheckIn();
        telegram.answer = TIMEOUT;
        sms.answer = TIMEOUT;
        moveTo(last);
        SendMessage old = sms.sent.getFirst();
        RestoredProcess.after(dataSource, id(), () -> assertThat(link(old, "POST", "/answer")).isEqualTo(200));
        telegram.answer = null;
        sms.answer = null;
        workAt(last.plus(Duration.ofMinutes(20)));
        assertThat(sms.sent).as("no old copy").hasSize(1);
        assertThat(telegram.sent).hasSize(1);
        assertThat(statuses("CHECK_IN")).contains("TELEGRAM DROPPED", "SMS DROPPED");
        assertThat(activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(link(old, "GET", "")).as("the link that arrived after the timeout").isEqualTo(200);

        moveTo(last.plus(Duration.ofDays(1)));
        assertThat(sms.sent).as("the fresh final check-in").hasSize(2);
        assertThat(dueAt()).isEqualTo(clock.now().plus(Duration.ofHours(1)));
    }

    /** The cancellation after the backup is lost: only a fresh notice starts the full period again. */
    @Test
    void afterARestoreTheOldWaitingNoticeIsNotRepeated() throws IOException {
        arm("TELEGRAM");
        telegram.answer = TIMEOUT;
        emails.answer = TIMEOUT;
        Instant start = waitingWithNoticeDue(Duration.ofDays(3));
        moveTo(start);
        int payloads = payloads();
        RestoredProcess.after(dataSource, id(),
                () -> owner.expect(200, "POST", "/api/v1/activation/cancel", reauth()));
        assertThat(statuses("WAITING_NOTICE")).containsExactlyInAnyOrder("EMAIL DROPPED", "TELEGRAM DROPPED");
        assertThat(payloads()).as("the texts are gone before a worker starts").isEqualTo(payloads - 2);
        telegram.answer = null;
        emails.answer = null;
        emails.sent.clear();
        workAt(start.plus(Duration.ofMinutes(20)));
        assertThat(emails.sent).as("no old copy").isEmpty();
        assertThat(activation().path("deliveryFault").asBoolean()).as("still paused").isTrue();

        moveTo(clock.now());
        assertThat(emails.sent).as("the fresh notice").hasSize(1);
        Instant end = instant(activation(), "waitingPeriodEndsAt");
        assertThat(end).isEqualTo(clock.now().plus(Duration.ofDays(7)));
        assertThat(emails.sent.getFirst().text()).contains(minute(end));
    }

    /** The final window counts from the retry, so its end is on time and not the sign of an outage. */
    @Test
    void theLastRetryOfAStepDoesNotLookLikeAnOutage() {
        arm("TELEGRAM");
        Instant last = upToTheFinalCheckIn();
        telegram.answer = TIMEOUT;
        moveTo(last);
        workAt(last.plus(MINUTE));
        workAt(last.plus(Duration.ofMinutes(5)));
        telegram.answer = null;
        workAt(last.plus(Duration.ofMinutes(15)));
        Instant expires = last.plus(Duration.ofMinutes(75));
        assertThat(dueAt()).isEqualTo(expires);
        telegram.sent.clear();
        moveTo(expires);

        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(telegram.sent).as("no second final check-in").extracting(SendMessage::getText)
                .noneMatch(text -> text.contains("последняя проверка"));
    }

    /** A late retry on the second channel moves neither the window nor its end. */
    @Test
    void aLateRetryOnAnotherChannelLeavesTheFinalWindowAsItIs() {
        arm("TELEGRAM", "SMS");
        Instant last = upToTheFinalCheckIn();
        sms.answer = TIMEOUT;
        moveTo(last);
        workAt(last.plus(MINUTE));
        workAt(last.plus(Duration.ofMinutes(5)));
        sms.answer = null;
        workAt(last.plus(Duration.ofMinutes(15)));
        assertThat(dueAt()).isEqualTo(last.plus(Duration.ofHours(1)));
        moveTo(last.plus(Duration.ofHours(1)));
        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** The worker may run before the late event. The old message is not repeated, and what arrived still answers. */
    @Test
    void afterAnOutageTheOldFinalCheckInIsNotRepeated() {
        arm("TELEGRAM", "SMS");
        Instant last = upToTheFinalCheckIn();
        sms.answer = TIMEOUT;
        moveTo(last);
        SendMessage old = sms.sent.getFirst();
        sms.answer = null;
        workAt(last.plus(Duration.ofHours(3)));
        assertThat(statuses("CHECK_IN")).contains("SMS DROPPED");
        moveTo(clock.now());
        workAt(last.plus(Duration.ofHours(4)));
        assertThat(sms.sent).as("nothing before the next check-in time").hasSize(1);
        assertThat(telegram.sent).hasSize(1);
        assertThat(link(old, "GET", "")).as("the link that arrived after the timeout").isEqualTo(200);

        moveTo(last.plus(Duration.ofDays(1)));
        assertThat(sms.sent).as("the fresh final check-in").hasSize(2);
        assertThat(link(old, "GET", "")).as("replaced").isEqualTo(410);
        assertThat(freshSmsToken()).isEqualTo(200);
        assertThat(activation().path("stage").asString()).isEqualTo("FINAL");
        assertThat(dueAt()).isEqualTo(clock.now().plus(Duration.ofHours(1)));
    }

    /**
     * No channel took the final check-in at 10:00, and the server stops before the retries. The next try is due the next
     * day, so nothing looks late when the server starts again at 03:00. A retry at that hour would open the answer
     * window at night, and the trusted persons would be asked at 04:00.
     */
    @Test
    void afterAnOutageAnUnconfirmedFinalCheckInDoesNotGoOutAtNight() {
        arm("TELEGRAM", "SMS");
        Instant last = upToTheFinalCheckIn();
        telegram.answer = TIMEOUT;
        sms.answer = TIMEOUT;
        moveTo(last);
        SendMessage old = sms.sent.getFirst();
        telegram.answer = null;
        sms.answer = null;
        Instant next = last.plus(Duration.ofDays(1));
        workAt(last.plus(Duration.ofHours(17)));
        moveTo(last.plus(Duration.ofHours(18)));
        assertThat(sms.sent).as("nothing at night").hasSize(1);
        assertThat(telegram.sent).hasSize(1);
        assertThat(activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(dueAt()).isEqualTo(next);
        assertThat(link(old, "GET", "")).as("the link that arrived after the timeout").isEqualTo(200);

        moveTo(next);
        assertThat(sms.sent).as("the final check-in at its time").hasSize(2);
        assertThat(dueAt()).isEqualTo(next.plus(Duration.ofHours(1)));
    }

    /** Telegram may ask to wait for hours; a check-in does not follow that into the night. */
    @Test
    void aCheckInIsNotSentMoreThanAnHourAfterItsTime() {
        arm("TELEGRAM");
        telegram.answer = DeliveryResult.rateLimited(Duration.ofHours(16));
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        telegram.answer = null;
        workAt(scheduled.plus(Duration.ofHours(16)));
        assertThat(telegram.sent).hasSize(1);
        assertThat(activation().path("state").asString()).isEqualTo("ACTIVE");
        moveTo(scheduled.plus(Duration.ofDays(1)));
        assertThat(telegram.sent).hasSize(2);
        assertThat(activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
    }

    /**
     * A retry of the old final check-in is under way when its window turns out to be late. Its "accepted" starts no
     * window, neither now nor when the new final check-in reaches no channel: only a retry of the new one does.
     */
    @Test
    void aRetryOfAReplacedFinalCheckInDoesNotConfirmTheNewOne() throws Exception {
        arm("TELEGRAM", "SMS");
        Instant last = upToTheFinalCheckIn();
        sms.answer = TIMEOUT;
        moveTo(last);
        clock.tick(MINUTE);
        Instant next = last.plus(Duration.ofDays(1));
        whileARetryIsUnderWay(() -> moveTo(last.plus(Duration.ofHours(3))));
        assertThat(history("CHECK_IN_SENT")).contains("SMS 2 ACCEPTED");
        assertThat(dueAt()).as("the old message starts no window").isEqualTo(next);

        telegram.answer = TIMEOUT;
        sms.answer = TIMEOUT;
        moveTo(next);
        JsonNode state = activation();
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("deliveryFault").asBoolean()).as("no channel took the new one").isTrue();
        telegram.answer = null;
        workAt(next.plus(MINUTE));
        assertThat(activation().path("deliveryFault").asBoolean()).isFalse();
        assertThat(dueAt()).as("the full window from the retry of the new one")
                .isEqualTo(next.plus(MINUTE).plus(Duration.ofHours(1)));
        moveTo(next.plus(MINUTE).plus(Duration.ofHours(1)));
        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /**
     * No channel confirmed the final check-in, a retry of it is under way, and the next try is late as well. The retry
     * starts no window, but what it brings to the phone answers.
     */
    @Test
    void aFinalCheckInWithoutConfirmationStartsNoWindowAfterAnOutageButAnswers() throws Exception {
        arm("SMS");
        Instant last = upToTheFinalCheckIn();
        sms.answer = TIMEOUT;
        moveTo(last);
        clock.tick(MINUTE);
        whileARetryIsUnderWay(() -> moveTo(last.plus(Duration.ofHours(27))));
        assertThat(activation().path("deliveryFault").asBoolean()).isTrue();
        assertThat(dueAt()).as("waits for the next check-in time").isEqualTo(last.plus(Duration.ofDays(2)));

        SendMessage arrived = sms.sent.getLast();
        assertThat(link(arrived, "GET", "")).isEqualTo(200);
        assertThat(link(arrived, "POST", "/answer")).isEqualTo(200);
        assertThat(activation().path("state").asString()).isEqualTo("ACTIVE");
        assertThat(link(arrived, "GET", "")).as("answered").isEqualTo(410);
    }

    /** A timeout says nothing about the message: when it arrived, its link must work, also before any retry. */
    @Test
    void aCheckInThatArrivedWithoutConfirmationAnswersUntilItIsReplaced() {
        arm("SMS");
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        SendMessage first = sms.sent.getFirst();
        assertThat(activation().path("state").asString()).isEqualTo("ACTIVE");
        assertThat(link(first, "GET", "")).isEqualTo(200);
        moveTo(scheduled.plus(Duration.ofDays(1)));
        assertThat(link(first, "GET", "")).as("a new one was sent").isEqualTo(410);

        assertThat(link(sms.sent.getLast(), "POST", "/answer")).isEqualTo(200);
        workAt(clock.now().plus(Duration.ofHours(1)));
        assertThat(sms.sent).as("no retry after the answer").hasSize(2);
        assertThat(activation().path("deliveryFault").asBoolean()).isFalse();
    }

    /** The same for the waiting period: an old notice does not start the countdown that the outage stopped. */
    @Test
    void aRetryOfAReplacedWaitingNoticeDoesNotStartTheCountdown() throws Exception {
        arm("SMS");
        sms.answer = TIMEOUT;
        Instant start = waitingWithNoticeDue(Duration.ofDays(3));
        moveTo(start);
        assertThat(activation().path("deliveryFault").asBoolean()).as("the email was accepted").isFalse();
        clock.tick(MINUTE);
        Instant back = start.plus(Duration.ofDays(4));
        whileARetryIsUnderWay(() -> {
            sms.answer = TIMEOUT;
            telegram.answer = TIMEOUT;
            emails.answer = TIMEOUT;
            moveTo(back);
        });
        assertThat(history("NOTICE_SENT")).contains("SMS 2 ACCEPTED");
        assertThat(activation().path("state").asString()).as("not released").isEqualTo("WAITING_PERIOD");
        assertThat(activation().path("deliveryFault").asBoolean()).as("still paused").isTrue();

        emails.answer = null;
        workAt(back.plus(MINUTE));
        assertThat(activation().path("deliveryFault").asBoolean()).isFalse();
        assertThat(instant(activation(), "waitingPeriodEndsAt")).isEqualTo(back.plus(MINUTE).plus(Duration.ofDays(7)));
        assertThat(emails.sent.getLast().text()).contains(day(back.plus(Duration.ofDays(7))));
    }

    // Messages that lost their meaning

    @Test
    void anAnswerStopsTheRetriesOfTheCheckIn() {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        assertThat(payloads()).isEqualTo(1);
        owner.expect(200, "POST", "/api/v1/activation/check-in", null);
        assertThat(payloads()).as("the text is deleted at once").isZero();
        workAt(scheduled.plus(Duration.ofHours(1)));

        assertThat(sms.sent).hasSize(1);
        assertThat(statuses("CHECK_IN")).containsExactlyInAnyOrder("TELEGRAM ACCEPTED", "SMS DROPPED");
    }

    @Test
    void afterACancellationNeitherTheRequestNorTheWaitingNoticeIsRepeated() {
        arm("TELEGRAM");
        long phone = OwnerChannels.subscribe(jdbc, phoneOf(trusted));
        escalate(() -> {
            telegram.answer = TIMEOUT;
            sms.answer = TIMEOUT;
        });
        assertThat(OwnerChannels.texts(sms, phone)).as("the SMS follows the failed Telegram message at once")
                .hasSize(1);
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM PENDING", "SMS PENDING");
        telegram.answer = null;
        telegram.sent.clear();
        owner.expect(200, "POST", "/api/v1/activation/cancel", reauth());
        clock.tick(Duration.ofMinutes(20));
        work();
        assertThat(telegram.sent).extracting(SendMessage::getText).noneMatch(text -> text.contains("не отвечает"));
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM DROPPED", "SMS DROPPED");

        emails.answer = TIMEOUT;
        telegram.answer = TIMEOUT;
        moveTo(waitingWithNoticeDue(Duration.ofDays(3)));
        owner.expect(200, "POST", "/api/v1/activation/cancel", reauth());
        emails.sent.clear();
        clock.tick(Duration.ofMinutes(20));
        work();
        assertThat(emails.sent).isEmpty();
        assertThat(statuses("WAITING_NOTICE")).containsOnly("EMAIL DROPPED", "TELEGRAM DROPPED");
    }

    @Test
    void theFirstChannelThatReachesAPersonEndsTheOther() {
        arm("TELEGRAM");
        long phone = OwnerChannels.subscribe(jdbc, phoneOf(trusted));
        escalate(() -> {
            telegram.answer = TIMEOUT;
            sms.answer = TIMEOUT;
        });
        telegram.sent.clear();
        sms.answer = null;
        telegram.answer = null;
        clock.tick(MINUTE);
        work();
        clock.tick(Duration.ofMinutes(20));
        work();

        assertThat(telegram.sent).hasSize(1);
        assertThat(OwnerChannels.texts(sms, phone)).as("no second message by SMS").hasSize(1);
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM ACCEPTED", "SMS DROPPED");
        assertThat(history("NOTICE_SENT")).containsExactlyInAnyOrder("TELEGRAM 1 FAILED", "SMS 1 FAILED",
                "TELEGRAM 2 ACCEPTED");
    }

    @Test
    void aDeletedOwnerLeavesNoRecordsAndGetsNoMessage() {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        moveTo(nextCheckIn());
        assertThat(rows()).isEqualTo(2);
        owner.expect(204, "DELETE", "/api/v1/account", reauth());
        clock.tick(Duration.ofHours(1));
        work();

        assertThat(rows()).isZero();
        assertThat(jdbc.sql("select count(*) from delivery_attempt").query(Integer.class).single()).isZero();
        assertThat(sms.sent).hasSize(1);
    }

    // The SMS of an invitation

    @Test
    void theOwnerSeesHowTheSmsOfAnInvitationWent() {
        String phone = "+7705" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        JsonNode created = invite(phone);
        assertThat(created.path("smsSent").asBoolean()).isFalse();
        UUID person = UUID.fromString(created.path("personId").asString());
        assertThat(invitationSms(person)).as("no phone uses this number").isEqualTo("FAILED");

        long emulator = OwnerChannels.subscribe(jdbc, phone);
        sms.answer = TIMEOUT;
        // With one and the same time nothing says which of the two messages is the newer one.
        clock.tick(Duration.ofSeconds(1));
        JsonNode resent = owner.expect(201, "POST", "/api/v1/persons/" + person + "/resend", null);
        assertThat(resent.path("smsSent").asBoolean()).isFalse();
        assertThat(invitationSms(person)).isEqualTo("RETRYING");
        sms.answer = null;
        clock.tick(MINUTE);
        work();
        assertThat(invitationSms(person)).isEqualTo("ACCEPTED");
        assertThat(OwnerChannels.texts(sms, emulator).getLast()).contains(resent.path("botLink").asString());
        assertThat(history("NOTICE_SENT")).as("the trust network is not in the history of the activation").isEmpty();
    }

    @Test
    void aDeletedPersonAndAUsedInvitationGetNoMoreSms() {
        sms.answer = TIMEOUT;
        List<UUID> persons = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String phone = "+7705" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
            OwnerChannels.subscribe(jdbc, phone);
            persons.add(UUID.fromString(invite(phone).path("personId").asString()));
        }
        assertThat(sms.sent).hasSize(2);
        owner.expect(204, "DELETE", "/api/v1/persons/" + persons.get(0), null);
        TestOwners.accept(jdbc, persons.get(1), TestOwners.bytes(32), clock.now());
        clock.tick(MINUTE);
        work();

        assertThat(sms.sent).hasSize(2);
        assertThat(statuses("INVITATION")).containsExactly("SMS DROPPED");
    }

    /** After a cancellation without new capsule keys the last window ends without a next event. */
    @Test
    void theLinkOfAnEndedWindowIsGoneWhileTheProcessWaitsForAnAnswer() {
        arm("SMS");
        Instant last = upToTheFinalCheckIn();
        jdbc.sql("insert into rekey_baseline (owner_id, capsule_id, key_version)"
                + " select owner_id, id, key_version from capsule where owner_id = ?").param(id()).update();
        jdbc.sql("update activation_process set rekey_required = true where owner_id = ?").param(id()).update();
        moveTo(last);
        SendMessage arrived = sms.sent.getLast();
        assertThat(link(arrived, "GET", "")).isEqualTo(200);
        moveTo(last.plus(Duration.ofHours(1)));
        assertThat(activation().path("state").asString()).as("nobody is asked").isEqualTo("CHECK_IN_PENDING");

        assertThat(link(arrived, "GET", "")).as("no window is open, so there is no time to show").isEqualTo(410);
        assertThat(link(arrived, "POST", "/answer")).as("an answer still ends the wait").isEqualTo(200);
        assertThat(activation().path("state").asString()).isEqualTo("ACTIVE");
    }

    // The request to the trusted persons is repeated

    /** Both channels fail for 16 minutes and work afterwards: the person is asked within a day, and once. */
    @Test
    void aRequestThatNoChannelTookGoesAgainAfterADay() {
        Instant asked = askedWhileEveryChannelTimesOut();
        String requestText = telegram.sent.getFirst().getText();
        for (int minute : new int[] {1, 5, 15, 16}) {
            workAt(asked.plus(Duration.ofMinutes(minute)));
        }
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM FAILED", "SMS FAILED");
        telegram.answer = null;
        sms.answer = null;
        telegram.sent.clear();

        moveTo(asked.plus(Duration.ofDays(1)).minusSeconds(1));
        assertThat(telegram.sent).isEmpty();
        moveTo(asked.plus(Duration.ofDays(1)));
        assertThat(telegram.sent).extracting(SendMessage::getText).containsExactly(requestText);
        JsonNode state = activation();
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).isZero();
        assertThat(jdbc.sql("select count(*) from activation_process where owner_id = ? and due_at is null").param(id())
                .query(Integer.class).single()).as("no transition was scheduled").isEqualTo(1);

        for (int day = 2; day <= 5; day++) {
            moveTo(asked.plus(Duration.ofDays(day)));
            work();
        }
        assertThat(telegram.sent).as("a person who was reached is not asked again").hasSize(1);
    }

    /** Blocked for good and without a phone that takes an SMS: nothing is left to retry, so only the repeat helps. */
    @Test
    void theRequestIsRepeatedEveryDayUntilAChannelTakesIt() {
        arm("TELEGRAM");
        escalate(() -> telegram.accepting = false);
        Instant asked = clock.now();
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM FAILED", "SMS FAILED");
        for (int day = 1; day <= 3; day++) {
            moveTo(asked.plus(Duration.ofDays(day)));
            work();
            assertThat(telegram.sent).as("day " + day).hasSize(1 + day);
        }
        telegram.accepting = true;
        for (int day = 4; day <= 8; day++) {
            moveTo(asked.plus(Duration.ofDays(day)));
            work();
        }
        assertThat(telegram.sent).as("three refused repeats and the one that arrived").hasSize(5);
        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** The first retry of the provider may come later than the repeat: two copies would then be on the way. */
    @Test
    void aRequestWhoseRetryIsStillOpenIsNotRepeated() {
        Instant asked = askedWhileEveryChannelTimesOut();
        telegram.sent.clear();
        moveTo(asked.plus(Duration.ofDays(1)));
        assertThat(telegram.sent).as("the worker did not run yet, so its retry is still open").isEmpty();
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM PENDING", "SMS PENDING");
        telegram.answer = null;
        work();
        assertThat(telegram.sent).hasSize(1);
        moveTo(asked.plus(Duration.ofDays(2)));
        work();
        assertThat(telegram.sent).as("the retry was accepted").hasSize(1);
    }

    @Test
    void aCancellationStopsTheRepeatedRequest() {
        Instant asked = failedRequest();
        owner.expect(200, "POST", "/api/v1/activation/cancel", reauth());
        Settled.await(messages);
        telegram.sent.clear();
        jdbc.sql("update activation_process set due_event = null, due_at = null where owner_id = ?").param(id()).update();
        moveTo(asked.plus(Duration.ofDays(1)));
        moveTo(asked.plus(Duration.ofDays(2)));
        assertThat(telegram.sent).isEmpty();
        assertThat(statuses("CONFIRMATION_REQUEST")).hasSize(2);
    }

    @Test
    void aRequestOfAnOlderActivationIsNotRepeatedInTheNextOne() {
        Instant asked = failedRequest();
        jdbc.sql("update activation_process set activation_id = ? where owner_id = ?").params(UUID.randomUUID(), id())
                .update();
        moveTo(asked.plus(Duration.ofDays(1)));
        moveTo(asked.plus(Duration.ofDays(2)));
        assertThat(telegram.sent).isEmpty();
    }

    @Test
    void aPersonWhoConfirmedIsNotAskedAgain() {
        Instant asked = failedRequest();
        confirmed();
        moveTo(asked.plus(Duration.ofDays(1)));
        moveTo(asked.plus(Duration.ofDays(2)));
        assertThat(telegram.sent).isEmpty();
        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** The person opened the Mini App without the message: its retries stop as well. */
    @Test
    void aRetryOfTheRequestStopsWhenThePersonConfirmed() {
        askedWhileEveryChannelTimesOut();
        confirmed();
        telegram.answer = null;
        sms.answer = null;
        telegram.sent.clear();
        sms.sent.clear();
        clock.tick(MINUTE);
        work();
        assertThat(telegram.sent).isEmpty();
        assertThat(sms.sent).isEmpty();
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM DROPPED", "SMS DROPPED");
    }

    // Locks

    /** A slow Telegram attempt is under way: the SMS to the same person waits for its result. */
    @Test
    void theChannelsOfOnePersonAreNotTriedAtTheSameTime() throws Exception {
        askedWhileEveryChannelTimesOut();
        telegram.answer = null;
        sms.answer = null;
        telegram.sent.clear();
        sms.sent.clear();
        clock.tick(MINUTE);
        CountDownLatch slow = new CountDownLatch(1);
        telegram.gate = slow;
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> worker = pool.submit(() -> outbox.sendDue(Channel.TELEGRAM));
            for (int i = 0; i < 1_000 && telegram.sent.isEmpty(); i++) {
                Thread.sleep(10);
            }
            assertThat(telegram.sent).as("the Telegram attempt is under way").hasSize(1);
            outbox.sendDue(Channel.SMS);
            assertThat(sms.sent).as("during the Telegram attempt").isEmpty();
            slow.countDown();
            worker.get(20, TimeUnit.SECONDS);
            outbox.sendDue(Channel.SMS);
            assertThat(sms.sent).as("Telegram took the message").isEmpty();
        } finally {
            slow.countDown();
            telegram.gate = null;
        }
    }

    /**
     * A result is written under the owner lock, which comes before the row of the delivery. In the other order the
     * worker and an answer that drops the message would wait for each other.
     */
    @Test
    void aResultWaitsForTheOwnerLockBeforeItTouchesTheDelivery() throws Exception {
        arm("SMS");
        sms.answer = TIMEOUT;
        moveTo(nextCheckIn());
        sms.answer = null;
        int before = sms.sent.size();
        clock.tick(MINUTE);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> worker = transaction.execute(status -> {
                ownerLock.lock(id());
                Future<?> retry = pool.submit(() -> outbox.sendDue(Channel.SMS));
                awaitABlockedTransaction();
                outbox.drop(id(), "CHECK_IN");
                return retry;
            });
            worker.get(20, TimeUnit.SECONDS);
        }
        assertThat(sms.sent).hasSize(before + 1);
        assertThat(statuses("CHECK_IN")).containsExactly("SMS DROPPED");
        assertThat(attempts("CHECK_IN", Channel.SMS, clock.now())).last().asString().endsWith("ACCEPTED null");
    }

    /** A loss report, a new key and an acceptance lock the owner, then the contact; a failed check does the same. */
    @Test
    void aFailedKeyCheckAndAChangeOfTheKeyDoNotBlockEachOther() throws Exception {
        arm("TELEGRAM");
        UUID contact = jdbc.sql("select contact_id from person where id = ?").param(trusted).query(UUID.class).single();
        long user = jdbc.sql("select telegram_user_id from contact where id = ?").param(contact).query(Long.class)
                .single();
        byte[] challenge = personKeys.challenge(user).value();
        emails.sent.clear();
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Throwable> check = transaction.execute(status -> {
                ownerLock.lockAll(List.of(id()));
                Future<Throwable> failing = pool.submit(
                        () -> catchThrowable(() -> personKeys.check(user, challenge, new byte[64])));
                awaitABlockedTransaction();
                jdbc.sql("select id from contact where id = ? for update").param(contact).query(UUID.class).single();
                return failing;
            });
            assertThat(check.get(20, TimeUnit.SECONDS)).as("422, not a deadlock").isInstanceOf(ApiException.class);
        }
        Settled.await(messages);
        assertThat(jdbc.sql("select key_check_failed_at is not null from contact where id = ?").param(contact)
                .query(Boolean.class).single()).as("the failure stays although the answer is 422").isTrue();
        assertThat(emails.sent).as("the owner is told").hasSize(1);
    }

    // What is stored and logged

    /** Written by another version of the server: decrypted, but not a message. */
    @Test
    void aTextThatIsNotAMessageEndsTheDelivery(CapturedOutput log) throws Exception {
        activation();
        outbox.store(Message.toOwner("CHECKS_STOPPED", id()), List.of(Content.email("Тема", "Текст")));
        UUID delivery = jdbc.sql("select id from delivery where owner_id = ?").param(id()).query(UUID.class).single();
        jdbc.sql("update delivery set payload = ? where id = ?")
                .params(StoredTexts.encrypted(context, delivery, "[\"Айгерим\"]"), delivery).update();
        clock.tick(MINUTE);
        work();

        assertThat(emails.sent).isEmpty();
        assertThat(statuses("CHECKS_STOPPED")).containsExactly("EMAIL FAILED");
        assertThat(attempts("CHECKS_STOPPED", Channel.EMAIL, clock.now())).containsExactly(
                "1 at 0: PERMANENT UNREADABLE");
        assertThat(log.getAll()).contains("A stored message cannot be read").doesNotContain("Айгерим")
                .doesNotContain("A delivery failed");
    }

    @Test
    void theRecordsAndTheLogHoldNoPersonalData(CapturedOutput log) {
        arm("TELEGRAM", "SMS");
        String ownerPhone = jdbc.sql("select phone from owner_phone where owner_id = ?").param(id())
                .query(String.class).single();
        sms.answer = TIMEOUT;
        telegram.answer = TIMEOUT;
        emails.answer = TIMEOUT;
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        String text = sms.sent.getFirst().getText();
        String token = text.substring(text.indexOf('#') + 1);
        String telegramUser = Long.toString(OwnerChannels.telegramOf(jdbc, id()));
        List<String> secrets = List.of(token, "checkin#", "на связи", "Алексей", ownerPhone, ownerPhone.substring(2),
                telegramUser, "owner-" + id(), "stand.example.kz");

        assertThat(payloads()).as("two texts wait for the next attempt").isEqualTo(2);
        for (byte[] payload : jdbc.sql("select payload from delivery where payload is not null").query(byte[].class)
                .list()) {
            assertThat(new String(payload, StandardCharsets.UTF_8)).doesNotContain(secrets);
        }
        assertThat(storedRows()).doesNotContain(secrets);
        workAt(scheduled.plus(MINUTE));
        workAt(scheduled.plus(Duration.ofMinutes(5)));
        workAt(scheduled.plus(Duration.ofMinutes(15)));
        // The first attempt of the warning belongs to this minute, not to the next tick.
        Settled.await(messages);

        for (int minute : new int[] {16, 20, 30}) {
            // The warning by email is tried as often.
            workAt(scheduled.plus(Duration.ofMinutes(minute)));
        }

        assertThat(statuses("CHECK_IN")).containsExactlyInAnyOrder("TELEGRAM FAILED", "SMS FAILED");
        assertThat(statuses("CHECK_INS_FAILING")).containsExactly("EMAIL FAILED");
        assertThat(payloads()).as("nothing left to send").isZero();
        assertThat(storedRows()).doesNotContain(secrets);
        assertThat(log.getAll()).contains("No attempt is left: CHECK_IN by SMS").doesNotContain(secrets);
    }

    @Test
    void theTextIsDeletedWhenAChannelAcceptsTheMessage() {
        arm("TELEGRAM", "SMS");
        sms.answer = TIMEOUT;
        moveTo(nextCheckIn());
        assertThat(payloads()).as("only the channel that failed").isEqualTo(1);
        sms.answer = null;
        clock.tick(MINUTE);
        work();
        assertThat(payloads()).isZero();
    }

    // Helpers

    private void work() {
        Settled.await(messages);
        for (Channel channel : Channel.values()) {
            outbox.sendDue(channel);
        }
    }

    private void workAt(Instant time) {
        clock.tick(Duration.between(clock.now(), time));
        work();
        login();
    }

    /** Moves the clock and processes the due events, without the worker. */
    private void moveTo(Instant time) {
        if (time.isAfter(clock.now())) {
            clock.tick(Duration.between(clock.now(), time));
        }
        dueEvents.processDue();
        Settled.await(messages);
        login();
    }

    private void login() {
        owner = new OwnerClient(port, TestOwners.login(jdbc, id(), clock.now()));
    }

    /** What a restarted server has: nothing but the database. */
    private Outbox freshWorker() {
        return context.getAutowireCapableBeanFactory().createBean(Outbox.class);
    }

    /** One line per attempt: its number, the second of its start and its result. */
    private List<String> attempts(String kind, Channel channel, Instant from) {
        return jdbc.sql("""
                select a.attempt, a.attempted_at, a.status, a.category from delivery_attempt a
                  join delivery d on d.id = a.delivery_id
                 where d.owner_id = ? and d.kind = ? and d.channel = ? order by a.attempted_at, a.attempt""")
                .params(id(), kind, channel.name())
                .query((rs, row) -> rs.getInt(1) + " at " + Duration.between(from,
                        rs.getObject(2, OffsetDateTime.class).toInstant()).toSeconds() + ": " + rs.getString(3) + " "
                        + rs.getString(4)).list();
    }

    private List<String> statuses(String kind) {
        return jdbc.sql("select channel || ' ' || status from delivery where owner_id = ? and kind = ?")
                .params(id(), kind).query(String.class).list();
    }

    private List<String> history(String type) {
        List<String> lines = new ArrayList<>();
        owner.expect(200, "GET", "/api/v1/activation/history", null).forEach(event -> {
            if (event.path("type").asString().equals(type)) {
                lines.add(event.path("channel").asString() + " " + event.path("attempt").asInt() + " "
                        + event.path("result").asString());
            }
        });
        return lines;
    }

    private int payloads() {
        return jdbc.sql("select count(*) from delivery where owner_id = ? and payload is not null").param(id())
                .query(Integer.class).single();
    }

    private int rows() {
        return jdbc.sql("select count(*) from delivery where owner_id = ?").param(id()).query(Integer.class).single();
    }

    /** Every column of every record of a delivery and of the history, as text. */
    private String storedRows() {
        return String.join("\n", jdbc.sql("""
                select row_to_json(d)::text from delivery d union all select row_to_json(a)::text from delivery_attempt a
                union all select row_to_json(e)::text from audit_event e where e.owner_id = ?""").param(id())
                .query(String.class).list()).replace(id().toString(), "owner");
    }

    private JsonNode activation() {
        return owner.expect(200, "GET", "/api/v1/activation", null);
    }

    private Instant nextCheckIn() {
        return instant(activation(), "nextCheckInAt");
    }

    private Instant dueAt() {
        return jdbc.sql("select due_at from activation_process where owner_id = ?").param(id())
                .query(OffsetDateTime.class).single().toInstant();
    }

    /** Opens the page of the last check-in link; its status. */
    private int freshSmsToken() {
        return link(sms.sent.getLast(), "GET", "");
    }

    /** The page of this SMS link, or its button with {@code /answer}; the status. */
    private int link(SendMessage message, String method, String action) {
        String path = "/api/v1/checkins/" + message.getText().substring(message.getText().indexOf('#') + 1) + action;
        HttpResponse<String> response = TestHttp.send(method, "http://127.0.0.1:" + port + path, null, "Origin",
                "https://stand.example.kz");
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), path, response);
        return response.statusCode();
    }

    /** A process in its waiting period whose next notice is due now and whose end comes after this time. */
    private Instant waitingWithNoticeDue(Duration left) {
        Instant now = clock.now();
        jdbc.sql("""
                update activation_process set state = 'WAITING_PERIOD', stage = null, check_in_token_hash = null,
                       due_event = 'WAITING_NOTICE', due_at = ?, waiting_ends_at = ?, waiting_paused = false
                 where owner_id = ?""")
                .params(utc(now), utc(now.plus(left)), id()).update();
        return now;
    }

    /** The first two check-ins go out and stay unanswered; when the final one is due. */
    private Instant upToTheFinalCheckIn() {
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        moveTo(scheduled.plus(Duration.ofDays(2)));
        telegram.sent.clear();
        sms.sent.clear();
        return scheduled.plus(Duration.ofDays(3));
    }

    /** Runs this while the due SMS retry waits for its answer; the emulator then accepts that retry. */
    private void whileARetryIsUnderWay(Runnable meanwhile) throws Exception {
        CountDownLatch slow = new CountDownLatch(1);
        int before = sms.sent.size();
        sms.answer = null;
        sms.gate = slow;
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> late = pool.submit(() -> outbox.sendDue(Channel.SMS));
            for (int i = 0; i < 1_000 && sms.sent.size() == before; i++) {
                Thread.sleep(10);
            }
            assertThat(sms.sent).as("the retry is under way").hasSize(before + 1);
            sms.gate = null;
            meanwhile.run();
            slow.countDown();
            late.get(30, TimeUnit.SECONDS);
        } finally {
            slow.countDown();
        }
    }

    /** From ACTIVE to AWAITING_CONFIRMATION without answers; {@code before} runs before the persons are asked. */
    private void escalate(Runnable before) {
        Instant scheduled = nextCheckIn();
        moveTo(scheduled);
        moveTo(scheduled.plus(Duration.ofDays(2)));
        moveTo(scheduled.plus(Duration.ofDays(3)));
        telegram.sent.clear();
        sms.sent.clear();
        before.run();
        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
        assertThat(activation().path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** Armed with these channels, daily check-ins at 10:00, one trusted person and one capsule. */
    private void arm(String... channels) {
        OwnerChannels.link(jdbc, id());
        if (List.of(channels).contains("SMS")) {
            OwnerChannels.phone(jdbc, id());
        }
        trusted = person("TRUSTED_PERSON");
        recipient = person("RECIPIENT");
        owner.expect(200, "PUT", "/api/v1/activation/settings", "{\"checkInIntervalDays\":1,\"checkInTime\":\"10:00\","
                + "\"timeZone\":\"Asia/Almaty\",\"channels\":[\"" + String.join("\",\"", channels)
                + "\"],\"k\":1,\"waitingPeriodDays\":7}");
        UUID capsule = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + capsule + "\",\"encryptedTitle\":\""
                + random(45) + "\",\"ownerWrappedKey\":\"" + random(61) + "\",\"recipientIds\":[\"" + recipient
                + "\"]}");
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", "{\"keyVersion\":1,\"uploadId\":\""
                + upload(capsule) + "\",\"k\":1,\"n\":1,\"scheme\":\"copy\",\"encryptedTitle\":\"" + random(45)
                + "\",\"ownerWrappedKey\":\"" + random(61) + "\",\"recipients\":" + TestOwners.recipientKeys(jdbc, capsule) + ",\"shares\":[{\"trustedPersonId\":\"" + trusted
                + "\",\"sealedShare\":\"" + random(85) + "\"}]}");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        jdbc.sql("delete from delivery").update();
        sms.sent.clear();
    }

    private UUID person(String role) {
        UUID personId = UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + role
                + "\"],\"name\":\"Айгерим\",\"phone\":\"+7709" + ThreadLocalRandom.current().nextInt(1_000_000,
                10_000_000) + "\"}").path("personId").asString());
        byte[] key = TestOwners.bytes(32);
        TestOwners.accept(jdbc, personId, key, clock.now());
        owner.expect(204, "POST", "/api/v1/persons/" + personId + "/verify-key", "{\"publicKey\":\""
                + Base64.getEncoder().encodeToString(key) + "\"}");
        return personId;
    }

    private JsonNode invite(String phone) {
        return owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"Дана\",\"phone\":\"" + phone + "\"}");
    }

    private @Nullable String invitationSms(UUID person) {
        for (JsonNode listed : owner.expect(200, "GET", "/api/v1/persons", null)) {
            if (listed.path("id").asString().equals(person.toString())) {
                return listed.path("invitationSms").asString();
            }
        }
        return null;
    }

    private String phoneOf(UUID person) {
        return jdbc.sql("select phone from person where id = ?").param(person).query(String.class).single();
    }

    private String upload(UUID capsule) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/capsules/"
                        + capsule + "/content"))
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

    /** The trusted person was asked now, and both channels time out. */
    private Instant askedWhileEveryChannelTimesOut() {
        arm("TELEGRAM");
        OwnerChannels.subscribe(jdbc, phoneOf(trusted));
        escalate(() -> {
            telegram.answer = TIMEOUT;
            sms.answer = TIMEOUT;
        });
        return clock.now();
    }

    /** The same, with every retry failed; afterwards the channels work. Returns the time of the request. */
    private Instant failedRequest() {
        Instant asked = askedWhileEveryChannelTimesOut();
        for (int minute : new int[] {1, 5, 15}) {
            workAt(asked.plus(Duration.ofMinutes(minute)));
        }
        assertThat(statuses("CONFIRMATION_REQUEST")).containsExactlyInAnyOrder("TELEGRAM FAILED", "SMS FAILED");
        telegram.answer = null;
        sms.answer = null;
        telegram.sent.clear();
        return asked;
    }

    /** A confirmation of the trusted person that does not start the waiting period. */
    private void confirmed() {
        jdbc.sql("""
                insert into confirmation (owner_id, activation_id, person_id, issued_at, signature, received_at, counted)
                select owner_id, activation_id, ?, 'test', ?, ?, false from activation_process where owner_id = ?""")
                .params(trusted, new byte[64], utc(clock.now()), id()).update();
        // The owner's own message about it is not the subject of these tests.
        jdbc.sql("""
                insert into confirmation_notice (owner_id, person_id, activation_id, told, sent_at, accepted, messages)
                select owner_id, ?, activation_id, 'NOT_COUNTED', ?, true, 1 from activation_process where owner_id = ?""")
                .params(trusted, utc(clock.now()), id()).update();
    }

    /** Until another transaction of this database waits for a lock. */
    private void awaitABlockedTransaction() {
        for (int i = 0; i < 1_000; i++) {
            if (jdbc.sql("select exists (select 1 from pg_locks where not granted)").query(Boolean.class).single()) {
                return;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError("no transaction waits for a lock");
    }

    private String reauth() {
        return "{\"authKey\":\"" + Base64.getEncoder().encodeToString(authKey) + "\"}";
    }

    private static String minute(Instant time) {
        return DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").format(time.atZone(ALMATY));
    }

    private static String day(Instant time) {
        return DateTimeFormatter.ofPattern("dd.MM.yyyy").format(time.atZone(ALMATY));
    }

    private static Instant instant(JsonNode node, String field) {
        return OffsetDateTime.parse(node.path(field).asString()).toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static String random(int bytes) {
        return Base64.getEncoder().encodeToString(TestOwners.bytes(bytes));
    }

    private UUID id() {
        return owner.owner().id();
    }
}
