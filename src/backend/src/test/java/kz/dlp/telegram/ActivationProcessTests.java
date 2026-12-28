package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ProblemCodes;
import kz.dlp.trust.PersonKeys;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The activation process (section 7.5; contract, "Activation"): arming, check-ins by Telegram and SMS, escalation to
 * AWAITING_CONFIRMATION, answers, cancellation, FR-NOT-13 and the return to NOT_ARMED. The business clock is the
 * real clock outside the demo, so the tests move the security clock and process the due events themselves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class ActivationProcessTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    BotUpdates bot;

    @Autowired
    SmsEmulator emulator;

    @Autowired
    DueEventProcessor dueEvents;

    @Autowired
    AuthKeyHasher hasher;

    @Autowired
    PersonKeys personKeys;

    @Autowired
    MessageQueue messages;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    OwnerClient owner;
    long ownerTelegram;
    UUID trusted;
    byte[] authKey;

    @BeforeEach
    void anOwner() {
        // Processes of earlier tests stay where they are: the clock moves on, and their check-ins would arrive here.
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("delete from confirmation_request").update();
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        ownerTelegram = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        authKey = TestOwners.bytes(32);
        jdbc.sql("update owner set auth_key_hash = ? where id = ?").params(hasher.hash(authKey), id()).update();
        telegram.sent.clear();
        telegram.answers.clear();
        telegram.accepting = true;
        sms.sent.clear();
        emails.sent.clear();
    }

    // Arming

    @Test
    void armingNeedsAReadyConfiguration() {
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("NOT_ARMED");
        assertThat(codes(state.path("readinessIssues")))
                .contains("NO_CAPSULES", "NOT_ENOUGH_TRUSTED_PERSONS", "CHANNEL_NOT_LINKED");
        HttpResponse<String> refused = owner.send("POST", "/api/v1/activation/arm", null);
        TestHttp.problem(refused, 409, "NOT_READY");
        assertThat(codes(TestHttp.json(refused).path("readinessIssues"))).contains("NO_CAPSULES");

        ready(30, "TELEGRAM");
        state = owner.expect(200, "POST", "/api/v1/activation/arm", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("readinessIssues")).isEmpty();
        assertThat(instant(state, "lastCheckInAnsweredAt")).isEqualTo(clock.now());
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(atTen(clock.now(), 30));
        assertThat(owner.expect(200, "POST", "/api/v1/activation/arm", null).path("activationId").asString())
                .as("arming again changes nothing").isEqualTo(state.path("activationId").asString());
        JsonNode history = owner.expect(200, "GET", "/api/v1/activation/history", null);
        assertThat(history.get(0).path("type").asString()).isEqualTo("STATE_CHANGED");
        assertThat(history.get(0).path("to").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void theOwnersClockExistsOnlyInTheDemoProfile() {
        owner.problem(404, "NOT_FOUND", "GET", "/api/v1/dev/owner-clock", null);
        owner.problem(404, "NOT_FOUND", "POST", "/api/v1/dev/owner-clock/next-event", null);
    }

    @Test
    void theActivationIdStaysTheSameFromTheFirstReadThroughArming() {
        String first = owner.expect(200, "GET", "/api/v1/activation", null).path("activationId").asString();
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("activationId").asString())
                .as("a second read in NOT_ARMED").isEqualTo(first);
        ready(30, "TELEGRAM");
        assertThat(owner.expect(200, "POST", "/api/v1/activation/arm", null).path("activationId").asString())
                .as("arming keeps the episode").isEqualTo(first);
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("activationId").asString())
                .isEqualTo(first);
    }

    @Test
    void theFirstReadAndTheFirstArmAtOnceBothSucceedWithOneActivationId() throws Exception {
        for (int round = 0; round < 3; round++) {
            if (round > 0) {
                owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
                ownerTelegram = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
            }
            ready(30, "TELEGRAM");
            // A fresh owner: no row yet, as before the first read.
            jdbc.sql("delete from activation_process where owner_id = ?").param(id()).update();
            List<HttpResponse<String>> responses = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(2);
                    Connection holder = dataSource.getConnection()) {
                // Arm waits for the owner lock first, then the read starts; both run when the lock is released.
                holder.setAutoCommit(false);
                try (PreparedStatement lock = holder.prepareStatement("select id from owner where id = ? for update")) {
                    lock.setObject(1, id());
                    lock.executeQuery().close();
                }
                Future<HttpResponse<String>> arm =
                        pool.submit(() -> owner.send("POST", "/api/v1/activation/arm", null));
                BlockedSessions.await(jdbc, 1);
                Future<HttpResponse<String>> read = pool.submit(() -> owner.send("GET", "/api/v1/activation", null));
                BlockedSessions.await(jdbc, 2);
                holder.rollback();
                responses.add(arm.get(30, TimeUnit.SECONDS));
                responses.add(read.get(30, TimeUnit.SECONDS));
            }
            for (HttpResponse<String> response : responses) {
                assertThat(response.statusCode()).as("round " + round + ": " + response.body()).isEqualTo(200);
            }
            assertThat(TestHttp.json(responses.get(1)).path("activationId").asString()).as("round " + round)
                    .isEqualTo(TestHttp.json(responses.get(0)).path("activationId").asString());
        }
    }

    @Test
    void aReadOfAStoredProcessDoesNotWaitForAnOwnerTransaction() throws Exception {
        JsonNode first = owner.expect(200, "GET", "/api/v1/activation", null);
        Instant updatedAt = jdbc.sql("select updated_at from activation_process where owner_id = ?").param(id())
                .query(OffsetDateTime.class).single().toInstant();
        try (ExecutorService pool = Executors.newSingleThreadExecutor();
                Connection holder = dataSource.getConnection()) {
            // Like a move of the owner's clock: the owner and the process row changed, not yet committed.
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("select id from owner where id = ? for update");
                    PreparedStatement update = holder.prepareStatement(
                            "update activation_process set updated_at = now() where owner_id = ?")) {
                lock.setObject(1, id());
                lock.executeQuery().close();
                update.setObject(1, id());
                update.executeUpdate();
            }
            try {
                HttpResponse<String> read = pool.submit(() -> owner.send("GET", "/api/v1/activation", null))
                        .get(5, TimeUnit.SECONDS);
                assertThat(read.statusCode()).isEqualTo(200);
                assertThat(TestHttp.json(read).path("activationId").asString())
                        .isEqualTo(first.path("activationId").asString());
            } finally {
                holder.rollback();
            }
        }
        assertThat(jdbc.sql("select updated_at from activation_process where owner_id = ?").param(id())
                .query(OffsetDateTime.class).single().toInstant()).as("the read wrote nothing").isEqualTo(updatedAt);
    }

    // Check-ins and escalation (FR-ACT-03)

    @Test
    void silenceEscalatesThroughThreeCheckInsToAwaitingConfirmation() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        moveTo(scheduled);
        SendMessage first = onlyTelegram();
        assertThat(first.getChatId()).isEqualTo(Long.toString(ownerTelegram));
        assertThat(first.getText()).startsWith("MURA: вы на связи?");
        assertThat(button(first).getText()).isEqualTo("Со мной всё хорошо");
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("stage").asString()).isEqualTo("SCHEDULED");
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(scheduled.plus(Duration.ofDays(2)));

        moveTo(scheduled.plus(Duration.ofDays(2)));
        SendMessage repeated = onlyTelegram();
        assertThat(repeated.getText()).startsWith("MURA: напоминаем о проверке");
        assertThat(press(first)).as("the old step's button").isEqualTo("Эта проверка уже не действует.");

        moveTo(scheduled.plus(Duration.ofDays(3)));
        assertThat(onlyTelegram().getText()).startsWith("MURA: последняя проверка");
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("stage").asString()).isEqualTo("FINAL");

        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)).minusSeconds(1));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .isEqualTo("CHECK_IN_PENDING");
        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
        state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.has("nextCheckInAt")).isFalse();
        assertThat(press(repeated)).isEqualTo("Эта проверка уже не действует.");
        owner.problem(409, "CANCEL_REQUIRED", "POST", "/api/v1/activation/check-in", null);

        List<String> transitions = new ArrayList<>();
        owner.expect(200, "GET", "/api/v1/activation/history", null).forEach(event -> {
            if (event.path("type").asString().equals("STATE_CHANGED")) {
                transitions.add(0, event.path("to").asString());
            }
        });
        assertThat(transitions).containsExactly("ACTIVE", "CHECK_IN_PENDING", "AWAITING_CONFIRMATION");
    }

    @Test
    void theOwnersButtonOrTheDashboardAnswersAndSchedulesTheNextCheckIn() {
        ready(7, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        moveTo(atTen(clock.now(), 7));
        SendMessage checkIn = onlyTelegram();

        assertThat(press(checkIn, ownerTelegram + 1)).as("another Telegram account")
                .isEqualTo("Эта проверка уже не действует.");
        moveTo(clock.now().plus(Duration.ofHours(5)));
        assertThat(press(checkIn)).isEqualTo("Спасибо, ответ записан.");
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(instant(state, "lastCheckInAnsweredAt")).isEqualTo(clock.now());
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(atTen(clock.now(), 7));
        assertThat(press(checkIn)).as("single use").isEqualTo("Эта проверка уже не действует.");

        moveTo(clock.now().plus(Duration.ofDays(2)));
        state = owner.expect(200, "POST", "/api/v1/activation/check-in", null);
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(atTen(clock.now(), 7));
        assertThat(owner.expect(200, "GET", "/api/v1/activation/history", null).get(0).path("channel").asString())
                .isEqualTo("WEB");
    }

    @Test
    void theSmsLinkOpensAPageThatAnswersOnlyWithItsButton() {
        ready(1, "SMS");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        moveTo(scheduled);
        SendMessage message = onlySms();
        assertThat(message.getText()).startsWith("SMS\n\nMURA: вы на связи?")
                .contains(" Ответить: https://stand.example.kz/checkin#");
        String token = message.getText().substring(message.getText().indexOf("#") + 1);

        JsonNode page = anonymous("GET", "/api/v1/checkins/" + token, 200);
        assertThat(page.path("ownerName").asString()).isEqualTo("Алексей");
        assertThat(page.path("stage").asString()).isEqualTo("SCHEDULED");
        assertThat(instant(page, "expiresAt")).isEqualTo(scheduled.plus(Duration.ofDays(2)));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .as("opening the page changes nothing").isEqualTo("CHECK_IN_PENDING");

        JsonNode answer = anonymous("POST", "/api/v1/checkins/" + token + "/answer", 200);
        assertThat(instant(answer, "nextCheckInAt")).isEqualTo(atTen(clock.now(), 1));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString()).isEqualTo("ACTIVE");
        anonymous("POST", "/api/v1/checkins/" + token + "/answer", 410);
        anonymous("GET", "/api/v1/checkins/" + token, 410);
    }

    // FR-NOT-13

    @Test
    void aCheckInWithoutConfirmedTransportIsNotMissed() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        telegram.accepting = false;
        moveTo(scheduled);
        telegram.sent.clear();
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(scheduled.plus(Duration.ofDays(1)));
        // The email about the fault may be a newer line of the history.
        JsonNode newestCheckIn = null;
        for (JsonNode event : owner.expect(200, "GET", "/api/v1/activation/history", null)) {
            if (newestCheckIn == null && "CHECK_IN_SENT".equals(event.path("type").asString())) {
                newestCheckIn = event;
            }
        }
        assertThat(newestCheckIn).isNotNull();
        assertThat(newestCheckIn.path("result").asString()).isEqualTo("FAILED");

        moveTo(scheduled.plus(Duration.ofDays(10)));
        telegram.sent.clear();
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .as("ten days of failures never escalate").isEqualTo("ACTIVE");

        telegram.accepting = true;
        Instant retry = atTen(clock.now(), 1);
        moveTo(retry);
        onlyTelegram();
        state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("deliveryFault").asBoolean()).isFalse();
        assertThat(instant(state, "nextCheckInAt")).as("the window starts at the confirmed send")
                .isEqualTo(retry.plus(Duration.ofDays(2)));
    }

    // An event that fails

    @Test
    void anEventThatAlwaysFailsStopsOnlyItsOwnOwner() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        UUID failing = TestOwners.failing(jdbc, clock.now(), scheduled.minusSeconds(60));
        // A second event of the same owner, due after the failing one and before the other owner's.
        UUID capsule = UUID.randomUUID();
        jdbc.sql("""
                insert into capsule (id, owner_id, encrypted_title, owner_wrapped_key, key_version, release_delay_days,
                                     created_at, updated_at)
                values (?, ?, ?, ?, 1, 0, now(), now())""")
                .params(capsule, failing, TestOwners.bytes(45), TestOwners.bytes(61)).update();
        jdbc.sql("""
                insert into released_capsule (capsule_id, owner_id, activation_id, available_at)
                values (?, ?, ?, ?)""")
                .params(capsule, failing, UUID.randomUUID(),
                        OffsetDateTime.ofInstant(scheduled.minusSeconds(30), ZoneOffset.UTC)).update();
        try {
            moveTo(scheduled);
            assertThat(processState()).as("the other owner's check-in went out").isEqualTo("CHECK_IN_PENDING");
            assertThat(notified(capsule)).as("no later event of the failing owner").isFalse();

            jdbc.sql("update activation_settings set time_zone = 'Asia/Almaty' where owner_id = ?").param(failing)
                    .update();
            moveTo(scheduled.plusSeconds(1));
            assertThat(notified(capsule)).as("the next run tries the owner again").isTrue();
        } finally {
            jdbc.sql("delete from owner where id = ?").param(failing).update();
        }
    }

    private boolean notified(UUID capsule) {
        return jdbc.sql("select notified from released_capsule where capsule_id = ?").param(capsule)
                .query(Boolean.class).single();
    }

    // The server was down (section 13.4)

    @Test
    void anOutageInTheFinalWindowSendsTheFinalCheckInAgainAtTheNextCheckInTime() {
        Instant sent = finalCheckIn();
        SendMessage old = onlyTelegram();

        // Back at 03:00: nobody is woken up, nobody is asked.
        moveTo(sent.plus(Duration.ofHours(17)));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).as("nobody is asked").isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("stage").asString()).isEqualTo("FINAL");
        assertThat(state.path("deliveryFault").asBoolean()).isFalse();
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(sent.plus(Duration.ofDays(1)));
        assertThat(telegram.sent).as("no message at night").isEmpty();

        moveTo(sent.plus(Duration.ofDays(1)));
        SendMessage again = onlyTelegram();
        assertThat(again.getText()).startsWith("MURA: последняя проверка");
        assertThat(press(old)).as("the old token").isEqualTo("Эта проверка уже не действует.");

        moveTo(clock.now().plus(Duration.ofHours(1)).minusSeconds(1));
        assertThat(processState()).isEqualTo("CHECK_IN_PENDING");
        assertThat(press(again)).isEqualTo("Спасибо, ответ записан.");
        assertThat(processState()).isEqualTo("ACTIVE");
    }

    @Test
    void theOldButtonAnswersUntilTheFinalCheckInGoesOutAgain() {
        Instant sent = finalCheckIn();
        SendMessage old = onlyTelegram();
        // Telegram kept the press for the bot while the server was down; the job runs before the bot reads it.
        moveTo(sent.plus(Duration.ofHours(3)));
        assertThat(press(old)).isEqualTo("Спасибо, ответ записан.");
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(atTen(clock.now(), 1));
    }

    @Test
    void theOldLinkAnswersUntilTheFinalCheckInGoesOutAgain() {
        ready(1, "SMS");
        Instant sent = finalCheckInOfTheReadyOwner();
        String text = onlySms().getText();
        String token = text.substring(text.indexOf("#") + 1);
        moveTo(sent.plus(Duration.ofHours(3)));
        assertThat(instant(anonymous("GET", "/api/v1/checkins/" + token, 200), "expiresAt"))
                .isEqualTo(sent.plus(Duration.ofDays(1)));
        anonymous("POST", "/api/v1/checkins/" + token + "/answer", 200);
        assertThat(processState()).isEqualTo("ACTIVE");
    }

    @Test
    void aFinalCheckInDueWhileTheServerWasDownWaitsForTheNextCheckInTime() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        moveTo(scheduled);
        moveTo(scheduled.plus(Duration.ofDays(2)));
        telegram.sent.clear();

        Instant due = scheduled.plus(Duration.ofDays(3));
        moveTo(due.plus(Duration.ofHours(17)));
        assertThat(telegram.sent).as("no message at night").isEmpty();
        assertThat(nextCheckIn()).isEqualTo(due.plus(Duration.ofDays(1)));
        moveTo(due.plus(Duration.ofDays(1)).plus(Duration.ofHours(1)));
        assertThat(onlyTelegram().getText()).as("an hour late is on time").startsWith("MURA: последняя проверка");
    }

    @Test
    void theRepeatedFinalWindowEndsInTheRequestToTrustedPersons() {
        Instant sent = finalCheckIn();
        moveTo(sent.plus(Duration.ofHours(5)));
        moveTo(sent.plus(Duration.ofDays(1)));
        assertThat(processState()).isEqualTo("CHECK_IN_PENDING");
        moveTo(clock.now().plus(Duration.ofHours(1)));
        assertThat(processState()).isEqualTo("AWAITING_CONFIRMATION");
    }

    @Test
    void anOutageOfAnHourAfterTheFinalWindowChangesNothing() {
        Instant sent = finalCheckIn();
        moveTo(sent.plus(Duration.ofHours(2)));
        assertThat(processState()).isEqualTo("AWAITING_CONFIRMATION");
    }

    @Test
    void aFinalCheckInThatCannotBeSentAgainIsNotMissed() {
        Instant sent = finalCheckIn();
        telegram.accepting = false;
        moveTo(sent.plus(Duration.ofHours(5)));
        moveTo(sent.plus(Duration.ofDays(1)));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(sent.plus(Duration.ofDays(2)));

        telegram.accepting = true;
        moveTo(sent.plus(Duration.ofDays(2)));
        telegram.sent.clear();
        assertThat(processState()).as("sent now, the window is open").isEqualTo("CHECK_IN_PENDING");
        moveTo(sent.plus(Duration.ofDays(2)).plus(Duration.ofHours(1)));
        assertThat(processState()).isEqualTo("AWAITING_CONFIRMATION");
    }

    @Test
    void aCheckInSentLateInTheDayKeepsItsFullWindow() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        moveTo(scheduled.plus(Duration.ofMinutes(13 * 60 + 30)));
        assertThat(nextCheckIn()).as("scheduled at 23:30, the repeated one not after 34.5 hours")
                .isEqualTo(scheduled.plus(Duration.ofDays(3)));
        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofMinutes(13 * 60 + 30)));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("stage").asString()).isEqualTo("REPEATED");
        assertThat(nextCheckIn()).as("repeated at 23:30, the final one not after 10.5 hours")
                .isEqualTo(scheduled.plus(Duration.ofDays(5)));
    }

    @Test
    void aCheckInSentAnHourLateKeepsTheSchedule() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        moveTo(scheduled.plus(Duration.ofHours(1)));
        assertThat(nextCheckIn()).isEqualTo(scheduled.plus(Duration.ofDays(2)));
    }

    @Test
    void aChangeToSummerTimeKeepsTheSchedule() {
        ready(1, "TELEGRAM");
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        jdbc.sql("update activation_settings set time_zone = 'Europe/Berlin' where owner_id = ?").param(id()).update();
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        ZoneOffsetTransition change = berlin.getRules().nextTransition(clock.now().plus(Duration.ofDays(3)));
        if (change.isOverlap()) {
            change = berlin.getRules().nextTransition(change.getInstant());
        }
        Instant sent = change.getInstant().atZone(berlin).toLocalDate().minusDays(1).atTime(LocalTime.of(10, 0)).atZone(berlin)
                .toInstant();
        // The repeated check-in goes out on the day before the change; the next 10:00 is 23 hours later.
        jdbc.sql("update activation_process set state = 'CHECK_IN_PENDING', stage = 'SCHEDULED', "
                + "due_event = 'SEND_REPEATED', due_at = ? where owner_id = ?")
                .params(OffsetDateTime.ofInstant(sent, ZoneOffset.UTC), id()).update();
        moveTo(sent.plusSeconds(1));
        assertThat(nextCheckIn()).isEqualTo(sent.plus(Duration.ofHours(23)));
    }

    /** The final check-in was just sent, on time; the time of the sending. */
    private Instant finalCheckIn() {
        ready(1, "TELEGRAM");
        return finalCheckInOfTheReadyOwner();
    }

    private Instant finalCheckInOfTheReadyOwner() {
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = atTen(clock.now(), 1);
        moveTo(scheduled);
        moveTo(scheduled.plus(Duration.ofDays(2)));
        telegram.sent.clear();
        sms.sent.clear();
        moveTo(scheduled.plus(Duration.ofDays(3)));
        return clock.now();
    }

    private Instant nextCheckIn() {
        return instant(owner.expect(200, "GET", "/api/v1/activation", null), "nextCheckInAt");
    }

    // Cancellation (FR-ACT-10)

    @Test
    void onlyAProcessThatAskedTrustedPersonsCanBeCancelled() {
        ready(1, "TELEGRAM");
        owner.problem(409, "NOTHING_TO_CANCEL", "POST", "/api/v1/activation/cancel", reauth(authKey));
        String first = owner.expect(200, "POST", "/api/v1/activation/arm", null).path("activationId").asString();
        owner.problem(409, "NOTHING_TO_CANCEL", "POST", "/api/v1/activation/cancel", reauth(authKey));
        escalate(1);

        owner.problem(401, ProblemCodes.UNAUTHENTICATED, "POST", "/api/v1/activation/cancel",
                reauth(TestOwners.bytes(32)));
        JsonNode state = owner.expect(200, "POST", "/api/v1/activation/cancel", reauth(authKey));
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("rekeyRequired").asBoolean()).isTrue();
        assertThat(state.path("activationId").asString()).isNotEqualTo(first);
        assertThat(codes(state.path("readinessIssues"))).contains("REKEY_REQUIRED");
        List<String> types = new ArrayList<>();
        owner.expect(200, "GET", "/api/v1/activation/history", null).forEach(e -> types.add(e.path("type").asString()));
        assertThat(types.subList(0, 3)).containsExactly("STATE_CHANGED", "CANCELLED", "STATE_CHANGED");
    }

    // Changes during the process and the return to NOT_ARMED (section 7.5)

    @Test
    void changesWaitUntilTheOwnerAnswersAndTooFewTrustedPersonsStopTheProcess() {
        ready(1, "TELEGRAM");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        moveTo(atTen(clock.now(), 1));
        telegram.sent.clear();
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"Дана\",\"phone\":\"+77019990000\"}");
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "PUT", "/api/v1/activation/settings", settings(1, "TELEGRAM", 1));
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "DELETE", "/api/v1/account/telegram-link", null);
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "DELETE", "/api/v1/persons/" + trusted, null);
        String capsule = owner.expect(200, "GET", "/api/v1/capsules", null).get(0).path("id").asString();
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "DELETE", "/api/v1/capsules/" + capsule, null);
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "POST", "/api/v1/persons/" + trusted + "/resend", null);
        owner.problem(409, ProblemCodes.ACTIVATION_IN_PROGRESS, "POST", "/api/v1/persons/" + trusted + "/verify-key",
                "{\"publicKey\":\"" + "A".repeat(43) + "=\"}");

        owner.expect(200, "POST", "/api/v1/activation/check-in", null);
        owner.expect(200, "PUT", "/api/v1/activation/settings", settings(1, "TELEGRAM", 2));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).as("k = 2 with one trusted person").isEqualTo("NOT_ARMED");
        assertThat(codes(state.path("readinessIssues"))).contains("NOT_ENOUGH_TRUSTED_PERSONS");
        Settled.await(messages);
        EmailMessage notice = only(emails.to("owner-" + id() + "@example.kz"));
        assertThat(notice.subject()).isEqualTo("MURA: проверки остановлены");
        // What to do is true in every case: comparing codes, or first inviting somebody.
        assertThat(notice.text()).contains("Откройте кабинет", "сверить коды", "пригласить", "сам обновит ключи капсул")
                .doesNotContain("запустите проверки снова");
        Settled.await(messages);
        assertThat(onlyTelegram().getText()).startsWith("MURA: проверки остановлены");
    }

    // Who can really confirm: the k of the stored shares and the keys they were sealed to

    @Test
    void aLowerKCountsOnlyWhenEveryCapsuleHasNewShares() {
        List<UUID> holders = armed(3, 3);
        UUID second = capsuleOf(3, holders);
        UUID first = capsuleIds().stream().filter(id -> !id.equals(second)).findFirst().orElseThrow();
        assertThat(neededConfirmations()).isEqualTo(3);

        owner.expect(200, "PUT", "/api/v1/activation/settings", settings(1, "TELEGRAM", 2));
        assertThat(neededConfirmations()).as("the stored shares still need three").isEqualTo(3);
        assertThat(processState()).as("three persons can give them").isEqualTo("ACTIVE");
        resplit(first, 2, holders);
        assertThat(neededConfirmations()).as("one capsule still needs three").isEqualTo(3);
        owner.expect(204, "DELETE", "/api/v1/capsules/" + second, null);
        assertThat(neededConfirmations()).as("the capsule with the old shares is deleted").isEqualTo(2);
        assertThat(processState()).isEqualTo("ACTIVE");
        owner.expect(200, "PUT", "/api/v1/activation/settings", settings(1, "TELEGRAM", 3));
        assertThat(neededConfirmations()).as("a larger k counts at once").isEqualTo(3);
        assertThat(processState()).isEqualTo("ACTIVE");
    }

    @Test
    void aRemovalStopsTheChecksWhenTheStoredSharesNeedMorePersonsThanTheNewK() {
        List<UUID> holders = armed(3, 3);
        owner.expect(200, "PUT", "/api/v1/activation/settings", settings(1, "TELEGRAM", 2));
        telegram.sent.clear();
        owner.expect(204, "DELETE", "/api/v1/persons/" + holders.get(2), null);
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).as("two persons hold shares that need three").isEqualTo("NOT_ARMED");
        assertThat(codes(state.path("readinessIssues"))).contains("NOT_ENOUGH_TRUSTED_PERSONS", "SHARES_OUTDATED");
        Settled.await(messages);
        assertThat(onlyTelegram().getText()).startsWith("MURA: проверки остановлены");

        resplit(capsuleIds().getFirst(), 2, holders.subList(0, 2));
        state = owner.expect(200, "POST", "/api/v1/activation/arm", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("k").asInt()).isEqualTo(2);
    }

    @Test
    void aPersonWithAReplacedKeyCountsOnlyWithANewShare() {
        List<UUID> holders = armed(3, 2);
        replaceKey(holders.get(0));
        assertThat(processState()).as("the other two still hold current shares").isEqualTo("ACTIVE");
        personKeys.reportLost(telegramUser(holders.get(1)));
        assertThat(processState()).as("the first person's share is sealed to the lost key").isEqualTo("NOT_ARMED");
    }

    @Test
    void aNewPersonNeverStopsTheChecksAndCountsOnlyWithAShareOfEveryCapsule() {
        List<UUID> holders = armed(2, 2);
        UUID other = capsuleOf(2, holders);
        UUID added = person("TRUSTED_PERSON");
        assertThat(processState()).as("a new verified trusted person").isEqualTo("ACTIVE");
        UUID promoted = person("RECIPIENT");
        owner.expect(200, "PATCH", "/api/v1/persons/" + promoted, "{\"roles\":[\"TRUSTED_PERSON\"]}");
        assertThat(processState()).as("a recipient who becomes a trusted person").isEqualTo("ACTIVE");
        resplit(other, 2, List.of(holders.get(0), holders.get(1), added, promoted));
        assertThat(processState()).as("one of two capsules has new shares").isEqualTo("ACTIVE");

        owner.expect(204, "DELETE", "/api/v1/persons/" + holders.get(1), null);
        assertThat(processState()).as("three verified persons, but only one can open the first capsule")
                .isEqualTo("NOT_ARMED");
    }

    // Due events (ADR 0005, check 3)

    @Test
    void twoProcessorsAtOnceSendEveryCheckInOnce() throws Exception {
        List<OwnerClient> owners = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            owners.add(i == 0 ? owner : new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Владелец")));
        }
        Instant due = null;
        for (OwnerClient client : owners) {
            owner = client;
            ownerTelegram = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
            ready(1, "TELEGRAM");
            owner.expect(200, "POST", "/api/v1/activation/arm", null);
            due = atTen(clock.now(), 1);
        }
        telegram.sent.clear();
        clock.tick(Duration.between(clock.now(), due));
        Callable<Integer> run = dueEvents::processDue;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            int processed = pool.invokeAll(List.of(run, run)).stream().mapToInt(future -> {
                try {
                    return future.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).sum();
            assertThat(processed).isEqualTo(5);
        }
        assertThat(telegram.sent).hasSize(5);
    }

    // Helpers

    /** Telegram (and SMS) linked, one trusted person and one recipient with VERIFIED keys, one capsule with shares. */
    private void ready(int intervalDays, String channel) {
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(id(), ownerTelegram).update();
        if (channel.equals("SMS")) {
            String phone = "+7708" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
            jdbc.sql("insert into owner_phone (owner_id, phone, verified_at) values (?, ?, now())")
                    .params(id(), phone).update();
            emulator.handle(update(ownerTelegram, "\"contact\":{\"phone_number\":\"" + phone
                    + "\",\"first_name\":\"A\",\"user_id\":" + ownerTelegram + "}"));
            sms.sent.clear();
        }
        trusted = person("TRUSTED_PERSON");
        UUID recipient = person("RECIPIENT");
        owner.expect(200, "PUT", "/api/v1/activation/settings", settings(intervalDays, channel, 1));
        UUID capsule = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + capsule + "\",\"encryptedTitle\":\""
                + b64(TestOwners.bytes(45)) + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61))
                + "\",\"recipientIds\":[\"" + recipient + "\"]}");
        String uploadId = upload(capsule);
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", "{\"keyVersion\":1,\"uploadId\":\""
                + uploadId + "\",\"k\":1,\"n\":1,\"scheme\":\"copy\",\"encryptedTitle\":\"" + b64(TestOwners.bytes(45))
                + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61)) + "\",\"recipients\":" + TestOwners.recipientKeys(jdbc, capsule) + ",\"shares\":[{\"trustedPersonId\":\""
                + trusted + "\",\"sealedShare\":\"" + b64(TestOwners.bytes(85)) + "\"}]}");
    }

    /** Armed with this many trusted persons and k, one capsule and check-ins every day. */
    private List<UUID> armed(int trustedPersons, int k) {
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(id(), ownerTelegram).update();
        List<UUID> holders = new ArrayList<>();
        for (int i = 0; i < trustedPersons; i++) {
            holders.add(person("TRUSTED_PERSON"));
        }
        owner.expect(200, "PUT", "/api/v1/activation/settings", settings(1, "TELEGRAM", k));
        capsuleOf(k, holders);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        return holders;
    }

    /** A capsule for a new recipient with content and shares of k for these persons. */
    private UUID capsuleOf(int k, List<UUID> holders) {
        UUID capsule = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + capsule + "\",\"encryptedTitle\":\""
                + b64(TestOwners.bytes(45)) + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61))
                + "\",\"recipientIds\":[\"" + person("RECIPIENT") + "\"]}");
        putShares(capsule, upload(capsule), k, holders);
        return capsule;
    }

    /** New shares of the same capsule key. */
    private void resplit(UUID capsule, int k, List<UUID> holders) {
        putShares(capsule, null, k, holders);
    }

    private void putShares(UUID capsule, @Nullable String uploadId, int k, List<UUID> holders) {
        StringBuilder shares = new StringBuilder();
        for (UUID holder : holders) {
            shares.append(shares.isEmpty() ? "" : ",").append("{\"trustedPersonId\":\"").append(holder)
                    .append("\",\"sealedShare\":\"").append(b64(TestOwners.bytes(85))).append("\"}");
        }
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", "{\"keyVersion\":1,"
                + (uploadId == null ? "" : "\"uploadId\":\"" + uploadId + "\",") + "\"k\":" + k + ",\"n\":"
                + holders.size() + ",\"scheme\":\"" + (k == 1 ? "copy" : "shamir") + "\",\"encryptedTitle\":\""
                + b64(TestOwners.bytes(45)) + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61))
                + "\",\"recipients\":" + TestOwners.recipientKeys(jdbc, capsule) + ",\"shares\":[" + shares + "]}");
    }

    private List<UUID> capsuleIds() {
        List<UUID> ids = new ArrayList<>();
        owner.expect(200, "GET", "/api/v1/capsules", null)
                .forEach(capsule -> ids.add(UUID.fromString(capsule.path("id").asString())));
        return ids;
    }

    private String processState() {
        return owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString();
    }

    private int neededConfirmations() {
        return owner.expect(200, "GET", "/api/v1/activation", null).path("k").asInt();
    }

    private long telegramUser(UUID personId) {
        return jdbc.sql("select telegram_user_id from contact where id = (select contact_id from person where id = ?)")
                .param(personId).query(Long.class).single();
    }

    /** The person loses the key and registers a new one, and the owner compares its code. */
    private void replaceKey(UUID personId) {
        byte[] key = TestOwners.bytes(32);
        personKeys.reportLost(telegramUser(personId));
        personKeys.replace(telegramUser(personId), key);
        owner.expect(204, "POST", "/api/v1/persons/" + personId + "/verify-key", "{\"publicKey\":\"" + b64(key) + "\"}");
    }

    private UUID person(String role) {
        UUID personId = UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + role
                + "\"],\"name\":\"Айгерим\",\"phone\":\"+7709" + ThreadLocalRandom.current().nextInt(1_000_000,
                10_000_000) + "\"}").path("personId").asString());
        byte[] key = TestOwners.bytes(32);
        TestOwners.accept(jdbc, personId, key, clock.now());
        owner.expect(204, "POST", "/api/v1/persons/" + personId + "/verify-key", "{\"publicKey\":\"" + b64(key) + "\"}");
        return personId;
    }

    private String upload(UUID capsule) {
        String path = "/api/v1/capsules/" + capsule + "/content";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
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

    private static String settings(int intervalDays, String channel, int k) {
        return "{\"checkInIntervalDays\":" + intervalDays + ",\"checkInTime\":\"10:00\",\"timeZone\":\"Asia/Almaty\","
                + "\"channels\":[\"" + channel + "\"],\"k\":" + k + ",\"waitingPeriodDays\":7}";
    }

    /** From ACTIVE to AWAITING_CONFIRMATION without answers. */
    private void escalate(int intervalDays) {
        Instant scheduled = atTen(clock.now(), intervalDays);
        moveTo(scheduled);
        moveTo(scheduled.plus(Duration.ofDays(2)));
        moveTo(scheduled.plus(Duration.ofDays(3)));
        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .isEqualTo("AWAITING_CONFIRMATION");
        telegram.sent.clear();
    }

    /** Moves the clock and processes due events; a new session, because the old one ended with the time. */
    private void moveTo(Instant time) {
        if (time.isAfter(clock.now())) {
            clock.tick(Duration.between(clock.now(), time));
        }
        dueEvents.processDue();
        owner = new OwnerClient(port, TestOwners.login(jdbc, id(), clock.now()));
    }

    private static Instant atTen(Instant from, int days) {
        LocalDate date = from.atZone(ALMATY).toLocalDate().plusDays(days);
        return date.atTime(LocalTime.of(10, 0)).atZone(ALMATY).toInstant();
    }

    private static Instant instant(JsonNode node, String field) {
        return OffsetDateTime.parse(node.path(field).asString()).toInstant();
    }

    private static List<String> codes(JsonNode issues) {
        List<String> codes = new ArrayList<>();
        issues.forEach(issue -> codes.add(issue.path("code").asString()));
        return codes;
    }

    private static InlineKeyboardButton button(SendMessage message) {
        return ((InlineKeyboardMarkup) message.getReplyMarkup()).getKeyboard().getFirst().getFirst();
    }

    private String press(SendMessage message) {
        return press(message, ownerTelegram);
    }

    /** Presses the message's button as this Telegram user; the short answer the bot shows. */
    private String press(SendMessage message, long user) {
        telegram.answers.clear();
        bot.handle(JSON.readValue("""
                {"update_id":2,"callback_query":{"id":"q1","chat_instance":"c1","data":"%s",
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"ru"}}}"""
                .formatted(button(message).getCallbackData(), user), Update.class));
        assertThat(telegram.answers).hasSize(1);
        return telegram.answers.getFirst().getText();
    }

    private SendMessage onlyTelegram() {
        List<SendMessage> sent = List.copyOf(telegram.sent);
        assertThat(sent).hasSize(1);
        telegram.sent.clear();
        return sent.getFirst();
    }

    private SendMessage onlySms() {
        List<SendMessage> sent = List.copyOf(sms.sent);
        assertThat(sent).hasSize(1);
        sms.sent.clear();
        return sent.getFirst();
    }

    private static <T> T only(List<T> list) {
        assertThat(list).hasSize(1);
        return list.getFirst();
    }

    private JsonNode anonymous(String method, String path, int status) {
        HttpResponse<String> response = TestHttp.send(method, "http://127.0.0.1:" + port + path, null,
                "Origin", "https://stand.example.kz");
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), path, response);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? JSON.createObjectNode() : TestHttp.json(response);
    }

    private static String reauth(byte[] key) {
        return "{\"authKey\":\"" + b64(key) + "\"}";
    }

    private UUID id() {
        return owner.owner().id();
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private Update update(long user, String content) {
        return JSON.readValue("""
                {"update_id":1,"message":{"message_id":1,"date":1,"chat":{"id":%d,"type":"private"},
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"ru"},%s}}"""
                .formatted(user, user, content), Update.class);
    }
}
