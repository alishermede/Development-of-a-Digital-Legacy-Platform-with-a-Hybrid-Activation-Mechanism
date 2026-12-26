package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.SplitClocksTestConfiguration;
import kz.dlp.TestHttp;
import kz.dlp.TestInitData;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.activation.ConfirmationNotices;
import kz.dlp.activation.InvalidShares;
import kz.dlp.auth.AuthKeyHasher;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableBusinessClock;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.crypto.Confirmation;
import kz.dlp.shared.crypto.Signatures;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The second half of the process (contract, "Activation"): trusted persons are asked, confirm with signed re-sealed
 * shares (format {@code dl/v2/confirmation}), the waiting period runs with its notices, the capsules are released and
 * a recipient opens them in the Mini App. Trusted persons and recipients have real Ed25519 keys.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, SplitClocksTestConfiguration.class,
        TelegramTestConfiguration.class})
class ConfirmationReleaseTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final String CONTENT = "c".repeat(100);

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
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    @Autowired
    MutableBusinessClock business;

    @Autowired
    InvalidShares invalidShares;

    @Autowired
    ConfirmationNotices notices;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    @Autowired
    MessageQueue messages;

    @Autowired
    HikariDataSource pool;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    ApplicationContext context;

    OwnerClient owner;
    byte[] authKey;
    List<Holder> trusted;
    Holder recipient;
    Holder secondRecipient;
    UUID capsule;

    /** A person with a Telegram account and a real key. */
    record Holder(UUID personId, long telegramUserId, Ed25519PrivateKeyParameters key) {
    }

    @BeforeEach
    void anOwner() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("delete from confirmation_request").update();
        jdbc.sql("update released_capsule set notified = true").update();
        jdbc.sql("delete from share_request").update();
        jdbc.sql("delete from share_report").update();
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        authKey = TestOwners.bytes(32);
        jdbc.sql("update owner set auth_key_hash = ? where id = ?").params(hasher.hash(authKey), id()).update();
        telegram.accepting = true;
        emails.accepting = true;
    }

    // Confirmations (FR-ACT-08, FR-CRY-16)

    @Test
    void trustedPersonsAreAskedAndTheKthConfirmationStartsTheWaitingPeriod() {
        ready(2, 0);
        armAndEscalate();
        for (Holder holder : trusted) {
            SendMessage asked = lastTo(holder.telegramUserId());
            assertThat(asked.getText()).startsWith("MURA: Алексей не отвечает на проверки связи.");
            assertThat(((InlineKeyboardMarkup) asked.getReplyMarkup()).getKeyboard().getFirst().getFirst()
                    .getWebApp().getUrl()).isEqualTo("https://stand.example.kz/mini");
        }
        Holder first = trusted.get(0);
        assertThat(status(first)).isEqualTo("CONFIRMATION_REQUESTED");
        JsonNode task = mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("trustedPersonId").asString()).isEqualTo(first.personId().toString());
        assertThat(task.path("capsules").get(0).path("recipients").get(0).path("recipientId").asString())
                .isEqualTo(recipient.personId().toString());
        assertThat(task.path("blockedRecipients")).isEmpty();

        confirm(first, task, clock.now().toString(), 202, null);
        confirm(first, task, clock.now().toString(), 202, null);
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).as("k - 1 and a repeated confirmation").isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).isEqualTo(1);
        assertThat(status(first)).isEqualTo("CONFIRMED");

        mini(first, "DELETE", "/api/v1/mini/confirmations/" + id() + "?activationId=" + task.path("activationId")
                .asString(), null, 204, null);
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("confirmations").asInt()).isZero();
        confirm(first, task, clock.now().toString(), 202, null);
        Holder second = trusted.get(1);
        confirm(second, mini(second, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);

        state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(state.path("confirmations").asInt()).isEqualTo(2);
        assertThat(instant(state, "waitingPeriodEndsAt")).isEqualTo(clock.now().plus(Duration.ofDays(7)));
        assertThat(emails.to(email()).getLast().subject()).isEqualTo("MURA: начался период ожидания");
        assertThat(lastTo(ownerTelegram()).getText()).startsWith("MURA: начался период ожидания");
        mini(first, "DELETE", "/api/v1/mini/confirmations/" + id() + "?activationId=" + task.path("activationId")
                .asString(), null, 409, "WAITING_PERIOD");
    }

    @Test
    void aConfirmationCountsOnlySignedRecentAndExact() {
        ready(1, 0);
        Holder holder = trusted.get(0);
        mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 409, "NOT_AWAITING_CONFIRMATION");
        armAndEscalate();
        JsonNode task = mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);

        String body = confirmation(holder, task, clock.now().toString(), new Ed25519PrivateKeyParameters(RANDOM), true);
        mini(holder, "POST", "/api/v1/mini/confirmations/" + id(), body, 422, "SIGNATURE_INVALID");
        confirm(holder, task, clock.now().minus(Duration.ofMinutes(11)).toString(), 422, "ISSUED_AT_OUT_OF_RANGE");
        mini(holder, "POST", "/api/v1/mini/confirmations/" + id(),
                confirmation(holder, task, clock.now().toString(), holder.key(), false), 422, "ITEMS_MISMATCH");
        String stale = body.replace(task.path("activationId").asString(), UUID.randomUUID().toString());
        mini(holder, "POST", "/api/v1/mini/confirmations/" + id(), stale, 409, "STALE_ACTIVATION");
        mini(recipient, "GET", "/api/v1/mini/confirmations/" + id(), null, 404, "NOT_FOUND");
        // A valid confirmation with null among its items, or with nothing else.
        String valid = confirmation(holder, task, clock.now().toString(), holder.key(), true);
        String withNull = valid.replaceFirst("\"items\":\\[", "\"items\":[null,");
        String onlyNull = valid.replaceFirst("\"items\":\\[.*]", "\"items\":[null]");
        assertThat(List.of(withNull, onlyNull)).doesNotContain(valid);
        mini(holder, "POST", "/api/v1/mini/confirmations/" + id(), withNull, 422, "INVALID");
        mini(holder, "POST", "/api/v1/mini/confirmations/" + id(), onlyNull, 422, "INVALID");
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("confirmations").asInt()).isZero();

        confirm(holder, task, clock.now().minus(Duration.ofMinutes(9)).toString(), 202, null);
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .isEqualTo("WAITING_PERIOD");
    }

    // A trusted person reports the event (FR-ACT-17)

    /** Without a missed check-in: the report asks the others, k confirmations start the waiting period, then release. */
    @Test
    void trustedPersonsStartTheWaitingPeriodWithoutMissedCheckIns() {
        ready(2, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        emails.sent.clear();
        telegram.sent.clear();
        Holder first = trusted.get(0);
        Holder second = trusted.get(1);

        report(first, 204, null);
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("startedBy").asString()).isEqualTo("REPORT");
        assertThat(state.path("confirmations").asInt()).as("the report is no confirmation").isZero();
        assertThat(emails.to(email()).getLast().subject())
                .isEqualTo("MURA: доверенное лицо сообщило, что с вами что-то случилось");
        assertThat(lastTo(ownerTelegram()).getText()).contains("отмените процесс").doesNotContain(nameOf(first));
        assertThat(lastTo(second.telegramUserId()).getText())
                .startsWith("MURA: доверенное лицо сообщило, что с человеком по имени Алексей что-то случилось.");
        assertThat(telegram.to(first.telegramUserId())).as("the person who reported is not asked").isEmpty();

        confirmNow(first);
        assertThat(emails.to(email()).getLast().text()).contains("сообщило одно из ваших доверенных лиц")
                .doesNotContain("Вы не ответили");
        assertThat(state()).as("k - 1").isEqualTo("AWAITING_CONFIRMATION");
        confirmNow(second);
        expectWaitingUntil(clock.now().plus(Duration.ofDays(7)));
        report(first, 409, "WAITING_PERIOD");
        runTo(clock.now().plus(Duration.ofDays(7)));
        assertThat(state()).isEqualTo("RELEASED");
        assertThat(shares()).hasSize(2);
        report(first, 409, "RELEASED");
        assertThat(jdbc.sql("select count(*) from audit_event where owner_id = ? and type = 'CHECK_IN_SENT'")
                .param(id()).query(Integer.class).single()).as("no check-in was needed").isZero();
        assertThat(jdbc.sql("select person_id from audit_event where owner_id = ? and type = 'REPORTED'")
                .param(id()).query(UUID.class).list()).containsExactly(first.personId());
    }

    @Test
    void theOwnerCancelsAReportedProcess() {
        ready(2, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        report(trusted.get(0), 204, null);
        confirmNow(trusted.get(0));
        confirmNow(trusted.get(1));
        owner.problem(409, "CANCEL_REQUIRED", "POST", "/api/v1/activation/check-in", null);
        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        assertThat(state()).isEqualTo("ACTIVE");
        assertThat(jdbc.sql("select count(*) from confirmation where owner_id = ?").param(id())
                .query(Integer.class).single()).isZero();
        report(trusted.get(0), 409, "REKEY_REQUIRED");
        commit(2);
        report(trusted.get(0), 204, null);
        assertThat(state()).isEqualTo("AWAITING_CONFIRMATION");
    }

    /** One person cannot start the waiting period alone, nor keep the check-ins from going on. */
    @Test
    void aReportThatNobodyConfirmsEndsAfterADayAndTheCheckInsGoOn() {
        ready(2, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant scheduled = instant(owner.expect(200, "GET", "/api/v1/activation", null), "nextCheckInAt");
        Instant reported = clock.now();
        report(trusted.get(0), 204, null);
        report(trusted.get(1), 204, null);
        assertThat(jdbc.sql("select due_event from activation_process where owner_id = ?").param(id())
                .query(String.class).single()).isEqualTo("REPORT_EXPIRED");
        assertThat(jdbc.sql("select count(*) from audit_event where owner_id = ? and type = 'REPORTED'").param(id())
                .query(Integer.class).single()).as("a second report changes nothing").isEqualTo(1);
        emails.sent.clear();
        runTo(reported.plus(Duration.ofHours(24)));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.has("startedBy")).isFalse();
        assertThat(state.path("rekeyRequired").asBoolean()).isFalse();
        assertThat(instant(state, "nextCheckInAt")).as("at the next check-in time at the latest")
                .isBeforeOrEqualTo(scheduled.isAfter(clock.now()) ? scheduled : clock.now().plus(Duration.ofDays(1)));
        assertThat(emails.to(email()).getLast().subject()).isEqualTo("MURA: сообщение никто не подтвердил");
        mini(trusted.get(0), "GET", "/api/v1/mini/confirmations/" + id(), null, 409, "NOT_AWAITING_CONFIRMATION");
    }

    @Test
    void aReportWithAConfirmationWaitsAndEndsADayAfterTheLastWithdrawal() {
        ready(2, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        report(trusted.get(0), 204, null);
        confirmNow(trusted.get(0));
        runTo(clock.now().plus(Duration.ofDays(5)));
        assertThat(state()).as("somebody stands behind the report").isEqualTo("AWAITING_CONFIRMATION");
        withdraw(trusted.get(0));
        runTo(clock.now().plus(Duration.ofHours(23)));
        assertThat(state()).isEqualTo("AWAITING_CONFIRMATION");
        runTo(clock.now().plus(Duration.ofHours(1)));
        assertThat(state()).isEqualTo("ACTIVE");
    }

    @Test
    void aReportDuringACheckInDoesNotWaitForItsEnd() {
        ready(1, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        moveTo(clock.now().atZone(ALMATY).toLocalDate().plusDays(1).atTime(LocalTime.of(10, 0)).atZone(ALMATY)
                .toInstant());
        assertThat(state()).isEqualTo("CHECK_IN_PENDING");
        report(trusted.get(0), 204, null);
        confirmNow(trusted.get(0));
        expectWaitingUntil(clock.now().plus(Duration.ofDays(7)));
    }

    @Test
    void onlyAPersonWhoseConfirmationWouldCountCanReportAndOnlyWhileTheChecksRun() {
        ready(1, 0);
        report(trusted.get(0), 409, "NOT_ARMED");
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        report(recipient, 404, "NOT_FOUND");
        trusted.add(person("TRUSTED_PERSON"));
        report(trusted.get(1), 409, "CANNOT_CONFIRM");
        assertThat(state()).isEqualTo("ACTIVE");
        for (int i = 0; i < 4; i++) {
            report(trusted.get(1), 409, "CANNOT_CONFIRM");
        }
        report(trusted.get(1), 429, "RATE_LIMITED");
    }

    /** Missed check-ins still ask the trusted persons, and still release nothing by themselves (FR-ACT-07). */
    @Test
    void silenceAsksTheTrustedPersonsButReleasesNothing() {
        ready(2, 0);
        armAndEscalate();
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("startedBy").asString())
                .isEqualTo("SILENCE");
        runTo(clock.now().plus(Duration.ofDays(60)));
        assertThat(state()).isEqualTo("AWAITING_CONFIRMATION");
    }

    private void report(Holder holder, int status, @Nullable String code) {
        mini(holder, "POST", "/api/v1/mini/owners/" + id() + "/report-event", null, status, code);
    }

    // The owner's messages about confirmations (FR-NOT-05)

    @Test
    void theOwnerLearnsOnEveryChannelOfAConfirmationAndAWithdrawal() {
        ready(2, 0);
        long phone = OwnerChannels.phone(jdbc, id());
        armAndEscalate();
        Holder holder = trusted.get(0);
        emails.sent.clear();
        telegram.sent.clear();
        sms.sent.clear();
        confirmNow(holder);
        String subject = "MURA: доверенное лицо подтвердило событие: 1 из 2";
        EmailMessage email = emails.to(email()).getLast();
        assertThat(email.subject()).isEqualTo(subject);
        assertThat(email.text()).contains("«" + nameOf(holder) + "»: получено подтверждение", "отмените процесс",
                "мастер-паролем", "https://stand.example.kz/").doesNotContain("не засчитано");
        // The preview of a Telegram message is on the lock screen of a phone that someone else may hold.
        assertThat(lastTo(ownerTelegram()).getText()).isEqualTo(subject + "\n\n"
                + email.text().replace("«" + nameOf(holder) + "»", "Доверенное лицо"));
        assertThat(OwnerChannels.texts(sms, phone)).hasSize(1);
        assertThat(OwnerChannels.texts(sms, phone).getFirst()).contains("MURA: подтвердили 1 из 2, что с вами что-то "
                + "случилось. Если всё хорошо, отмените: https://stand.example.kz/").doesNotContain(nameOf(holder));
        assertThat(telegram.to(holder.telegramUserId())).isEmpty();
        assertThat(jdbc.sql("select count(*) from audit_event where owner_id = ? and type = 'NOTICE_SENT' "
                + "and person_id is null and result = 'ACCEPTED'").param(id()).query(Integer.class).single())
                .as("one history line for each channel").isEqualTo(3);

        confirmNow(holder);
        assertThat(emails.to(email())).as("the same confirmation again").hasSize(1);
        clock.tick(Duration.ofHours(1));
        withdraw(holder);
        assertThat(emails.to(email())).hasSize(2);
        assertThat(emails.to(email()).getLast().text()).contains("«" + nameOf(holder) + "»: подтверждение отозвано");
        assertThat(lastTo(ownerTelegram()).getText()).contains("Доверенное лицо: подтверждение отозвано")
                .doesNotContain(nameOf(holder));
        assertThat(emails.to(email()).getLast().subject()).isEqualTo("MURA: подтверждение отозвано: 0 из 2");
        assertThat(emails.to(email()).getLast().text()).contains("Процесс продолжается", "мастер-паролем");
        assertThat(OwnerChannels.texts(sms, phone).getLast())
                .contains("MURA: подтверждение отозвано, осталось 0 из 2. Если всё хорошо, отмените: ");
    }

    @Test
    void theConfirmationThatStartsTheWaitingPeriodSendsOnlyItsNotice() {
        ready(2, 0);
        armAndEscalate();
        confirmNow(trusted.get(0));
        emails.sent.clear();
        telegram.sent.clear();
        confirmNow(trusted.get(1));
        assertThat(emails.to(email())).hasSize(1);
        assertThat(emails.to(email()).getFirst().subject()).isEqualTo("MURA: начался период ожидания");
        assertThat(telegram.to(ownerTelegram())).hasSize(1);
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        assertThat(emails.to(email())).hasSize(1);
    }

    @Test
    void aConfirmationThatDoesNotCountSaysSo() {
        ready(1, 0);
        capsule = createCapsule(0);
        commit(1);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        trusted.add(person("TRUSTED_PERSON"));
        commit(2, 1);
        escalate();
        jdbc.sql("update owner set language = 'kk' where id = ?").param(id()).update();
        emails.sent.clear();
        confirmNow(trusted.get(1));
        EmailMessage email = emails.to(email()).getLast();
        assertThat(email.subject()).isEqualTo("MURA: растау есепке алынбады: 0 / 1");
        assertThat(email.text()).contains("Бұл растау есепке алынбады", "мастер-құпиясөзбен");
    }

    /** Confirming and withdrawing in turn: at most a message an hour, then one a day, always with the last state. */
    @Test
    void changesOfOnePersonAreBoundedAndTheLastStateIsTold() {
        ready(3, 0);
        armAndEscalate();
        Holder restless = trusted.get(0);
        emails.sent.clear();
        confirmNow(restless);
        withdraw(restless);
        confirmNow(restless);
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        assertThat(emails.to(email())).as("the state is the one told").hasSize(1);
        withdraw(restless);
        confirmNow(restless);
        withdraw(restless);
        assertThat(subjects()).as("the first change after an hour goes at once").hasSize(2);
        // Another person is not held back by the first one.
        confirmNow(trusted.get(1));
        assertThat(subjects()).hasSize(3);
        assertThat(subjects().getLast()).isEqualTo("MURA: доверенное лицо подтвердило событие: 1 из 3");
        confirmNow(restless);
        clock.tick(Duration.ofMinutes(59));
        noticesWaiting();
        assertThat(subjects()).hasSize(3);
        clock.tick(Duration.ofMinutes(1));
        noticesWaiting();
        assertThat(subjects()).hasSize(4);
        assertThat(subjects().getLast()).isEqualTo("MURA: доверенное лицо подтвердило событие: 2 из 3");
        for (int message = 4; message <= 5; message++) {
            clock.tick(Duration.ofHours(1));
            if (message == 4) {
                withdraw(restless);
            } else {
                confirmNow(restless);
            }
            assertThat(subjects()).hasSize(message + 1);
        }
        withdraw(restless);
        clock.tick(Duration.ofHours(23));
        noticesWaiting();
        assertThat(subjects()).as("after five messages one a day").hasSize(6);
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        noticesWaiting();
        assertThat(subjects()).hasSize(7);
        assertThat(subjects().getLast()).isEqualTo("MURA: подтверждение отозвано: 1 из 3");
    }

    @Test
    void theHourBetweenTwoMessagesIsRealTime() {
        ready(3, 0);
        armAndEscalate();
        emails.sent.clear();
        confirmNow(trusted.get(0));
        business.lead(Duration.ofDays(3));
        try {
            withdraw(trusted.get(0));
            noticesWaiting();
            assertThat(subjects()).hasSize(1);
        } finally {
            business.lead(Duration.ZERO);
        }
    }

    /** No channel works: nothing is lost, the state of the moment goes when one works again. */
    @Test
    void aMessageNoChannelTookIsTriedAgainWithTheStateOfThen() {
        ready(3, 0);
        armAndEscalate();
        emails.sent.clear();
        telegram.accepting = false;
        emails.accepting = false;
        confirmNow(trusted.get(0));
        assertThat(subjects()).hasSize(1);
        clock.tick(Duration.ofMinutes(59));
        noticesWaiting();
        assertThat(subjects()).hasSize(1);
        clock.tick(Duration.ofMinutes(1));
        noticesWaiting();
        assertThat(subjects()).hasSize(2);
        telegram.accepting = true;
        emails.accepting = true;
        confirmNow(trusted.get(1));
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        assertThat(subjects()).hasSize(4);
        assertThat(subjects().getLast()).isEqualTo("MURA: доверенное лицо подтвердило событие: 2 из 3");
        clock.tick(Duration.ofDays(2));
        noticesWaiting();
        assertThat(subjects()).as("told once").hasSize(4);
    }

    /** An exception is a refusal of that channel only: the others are still tried, and nobody is told twice. */
    @Test
    void aChannelThatFailsWithAnExceptionDidNotTakeTheMessage() {
        ready(2, 0);
        long phone = OwnerChannels.phone(jdbc, id());
        armAndEscalate();
        emails.sent.clear();
        sms.sent.clear();
        telegram.failingChat = Long.toString(ownerTelegram());
        try {
            confirmNow(trusted.get(0));
            assertThat(OwnerChannels.texts(sms, phone)).as("the channel after the failed one").hasSize(1);
            clock.tick(Duration.ofHours(1));
            noticesWaiting();
            assertThat(subjects()).as("a channel took it").hasSize(1);
        } finally {
            telegram.failingChat = null;
        }
    }

    @Test
    void anExceptionWithNoChannelLeftLeadsToANewAttempt() {
        ready(2, 0);
        armAndEscalate();
        emails.sent.clear();
        emails.accepting = false;
        telegram.failingChat = Long.toString(ownerTelegram());
        try {
            confirmNow(trusted.get(0));
        } finally {
            telegram.failingChat = null;
            emails.accepting = true;
        }
        clock.tick(Duration.ofMinutes(59));
        noticesWaiting();
        assertThat(subjects()).hasSize(1);
        clock.tick(Duration.ofMinutes(1));
        noticesWaiting();
        clock.tick(Duration.ofDays(1));
        noticesWaiting();
        assertThat(subjects()).as("told an hour later, once").hasSize(2);
    }

    /** The server stops while a channel hangs, after another one refused: the message goes after the restart. */
    @Test
    void aMessageInterruptedByAStopGoesAfterTheRestart() throws Exception {
        ready(2, 0);
        armAndEscalate();
        emails.sent.clear();
        telegram.sent.clear();
        emails.accepting = false;
        telegram.gate = new CountDownLatch(1);
        try {
            confirmWithoutWaiting(trusted.get(0));
            awaitSent(1);
            messages.stop();
        } finally {
            telegram.gate = null;
            emails.accepting = true;
            messages.start();
        }
        Settled.await(messages);
        assertThat(subjects()).hasSize(1);
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        clock.tick(Duration.ofDays(1));
        noticesWaiting();
        assertThat(subjects()).hasSize(2);
    }

    /** Messages that nobody took do not use up the five frequent ones. */
    @Test
    void afterALongOutageTheOwnerIsToldWithinAnHour() {
        ready(2, 0);
        armAndEscalate();
        emails.sent.clear();
        telegram.accepting = false;
        emails.accepting = false;
        confirmNow(trusted.get(0));
        for (int hour = 1; hour <= 7; hour++) {
            clock.tick(Duration.ofHours(1));
            noticesWaiting();
        }
        assertThat(subjects()).hasSize(8);
        telegram.accepting = true;
        emails.accepting = true;
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        clock.tick(Duration.ofDays(1));
        noticesWaiting();
        assertThat(subjects()).hasSize(9);
    }

    /** After five messages the next is a day later, but if no channel takes that one, it goes an hour later. */
    @Test
    void aFailureAfterFiveMessagesIsTriedAgainAfterAnHour() {
        ready(3, 0);
        armAndEscalate();
        Holder restless = trusted.get(0);
        emails.sent.clear();
        for (int message = 1; message <= 5; message++) {
            if (message % 2 == 1) {
                confirmNow(restless);
            } else {
                withdraw(restless);
            }
            assertThat(subjects()).hasSize(message);
            clock.tick(Duration.ofHours(1));
        }
        clock.tick(Duration.ofHours(23));
        telegram.accepting = false;
        emails.accepting = false;
        withdraw(restless);
        assertThat(subjects()).hasSize(6);
        telegram.accepting = true;
        emails.accepting = true;
        clock.tick(Duration.ofHours(1));
        noticesWaiting();
        assertThat(subjects()).hasSize(7);
    }

    /** One chat throws: that person gets the SMS instead, nobody is asked twice, and the process moves on. */
    @Test
    void aThrowingChatNeitherStopsTheProcessNorRepeatsTheRequestToTheOthers() {
        ready(3, 0);
        Holder failing = trusted.get(1);
        long phone = OwnerChannels.subscribe(jdbc, jdbc.sql("select phone from person where id = ?")
                .param(failing.personId()).query(String.class).single());
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        telegram.sent.clear();
        sms.sent.clear();
        telegram.failingChat = Long.toString(failing.telegramUserId());
        try {
            escalate();
            for (int tick = 0; tick < 3; tick++) {
                dueEvents.processDue();
            }
            for (Holder holder : trusted) {
                assertThat(telegram.to(holder.telegramUserId())).hasSize(1);
            }
            assertThat(OwnerChannels.texts(sms, phone)).hasSize(1);

            // The cancellation tells the same persons in its own transaction.
            owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
            for (Holder holder : trusted) {
                assertThat(telegram.to(holder.telegramUserId())).hasSize(2);
            }
            assertThat(OwnerChannels.texts(sms, phone)).hasSize(2);
        } finally {
            telegram.failingChat = null;
        }
    }

    /** A check-in whose channels throw was not sent: a delivery fault and the next attempt a day later. */
    @Test
    void aCheckInWhoseChannelsThrowIsAFailedSendNotAnEndlessOne() {
        ready(2, 0);
        long phone = OwnerChannels.phone(jdbc, id());
        jdbc.sql("update activation_settings set sms = true where owner_id = ?").param(id()).update();
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        telegram.sent.clear();
        sms.sent.clear();
        telegram.failingChat = Long.toString(ownerTelegram());
        sms.failing = true;
        try {
            Instant scheduled = clock.now().atZone(ALMATY).toLocalDate().plusDays(1).atTime(LocalTime.of(10, 0))
                    .atZone(ALMATY).toInstant();
            moveTo(scheduled);
            dueEvents.processDue();
            dueEvents.processDue();
        } finally {
            telegram.failingChat = null;
            sms.failing = false;
        }
        assertThat(telegram.to(ownerTelegram())).hasSize(1);
        assertThat(OwnerChannels.texts(sms, phone)).hasSize(1);
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
    }

    /** The server stops while the message about invalid shares is being sent: it goes after the restart. */
    @Test
    void aRequestForANewShareInterruptedByAStopGoesAfterTheRestart() throws Exception {
        releasedByTwoOfThree(false);
        List<String> reported = shares();
        telegram.sent.clear();
        emails.sent.clear();
        emails.accepting = false;
        telegram.gate = new CountDownLatch(1);
        try {
            assertThat(send(recipient, "POST", reports(), body(reported)).statusCode()).isEqualTo(200);
            awaitSent(4);
            messages.stop();
        } finally {
            telegram.gate = null;
            emails.accepting = true;
            messages.start();
        }
        Settled.await(messages);
        clock.tick(Duration.ofMinutes(59));
        sendWaiting();
        expectMessages(1);
        clock.tick(Duration.ofMinutes(1));
        sendWaiting();
        expectMessages(2);
        clock.tick(Duration.ofDays(2));
        sendWaiting();
        expectMessages(2);
    }

    /** The waiting period starts while a slow channel has the message: the later channels do not get the old state. */
    @Test
    void anOutdatedMessageIsNotGivenToTheNextChannel() throws Exception {
        ready(2, 0);
        long phone = OwnerChannels.phone(jdbc, id());
        armAndEscalate();
        sms.sent.clear();
        telegram.sent.clear();
        CountDownLatch gate = new CountDownLatch(1);
        telegram.gate = gate;
        try {
            confirmWithoutWaiting(trusted.get(0));
            awaitSent(1);
            telegram.gate = null;
            confirmWithoutWaiting(trusted.get(1));
        } finally {
            telegram.gate = null;
            gate.countDown();
        }
        Settled.await(messages);
        assertThat(OwnerChannels.texts(sms, phone)).hasSize(1);
        assertThat(OwnerChannels.texts(sms, phone).getFirst()).contains("начался период ожидания");
    }

    /** The shares were made with k = 3, so 3 are needed although the settings say 2. */
    @Test
    void theMessageSaysHowManyConfirmationsTheStoredSharesNeed() {
        ready(3, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        settings(2);
        escalate();
        emails.sent.clear();
        confirmNow(trusted.get(0));
        assertThat(subjects()).containsExactly("MURA: доверенное лицо подтвердило событие: 1 из 3");
    }

    @Test
    void theSamePersonIsToldAgainInTheNextActivation() {
        ready(2, 0);
        armAndEscalate();
        confirmNow(trusted.get(0));
        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        commit(2, 2);
        escalate();
        emails.sent.clear();
        confirmNow(trusted.get(0));
        assertThat(subjects()).containsExactly("MURA: доверенное лицо подтвердило событие: 1 из 2");
    }

    /** The queue loses the message; meanwhile the owner cancels: nothing is left to say. */
    @Test
    void aWaitingMessageGoesWithTheJobButNotAfterACancellation() {
        ready(2, 0);
        armAndEscalate();
        emails.sent.clear();
        confirmWhileTheQueueIsStopped(trusted.get(0));
        assertThat(subjects()).isEmpty();
        noticesWaiting();
        assertThat(subjects()).hasSize(1);
        for (int minutes = 0; minutes < 60; minutes += 20) {
            clock.tick(Duration.ofMinutes(20));
            owner.expect(200, "GET", "/api/v1/activation", null);
        }
        JsonNode task = mini(trusted.get(0), "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        messages.stop();
        try {
            mini(trusted.get(0), "DELETE", "/api/v1/mini/confirmations/" + id() + "?activationId="
                    + task.path("activationId").asString(), null, 204, null);
        } finally {
            messages.start();
        }
        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        noticesWaiting();
        assertThat(subjects()).as("after the cancellation").hasSize(1);
    }

    /** The message waits in the queue for the owner lock while the owner cancels or deletes the account. */
    @Test
    void aMessageThatMeetsACancellationOrADeletedAccountIsNotSent() {
        ready(2, 0);
        armAndEscalate();
        emails.sent.clear();
        UUID person = trusted.get(0).personId();
        confirmWhileTheQueueIsStopped(trusted.get(0));
        overtaken(person, () -> jdbc.sql("update activation_process set activation_id = ?, state = 'ACTIVE' "
                + "where owner_id = ?").params(UUID.randomUUID(), id()).update());
        overtaken(person, () -> jdbc.sql("update activation_process set state = 'WAITING_PERIOD' where owner_id = ?")
                .param(id()).update());
        overtaken(person, () -> jdbc.sql("delete from owner where id = ?").param(id()).update());
        assertThat(emails.sent).isEmpty();
    }

    /** The answer to the person does not wait for a slow channel, and nothing is locked meanwhile. */
    @Test
    void aSlowChannelHoldsNeitherTheConfirmationNorALock() throws Exception {
        ready(2, 0);
        armAndEscalate();
        Holder holder = trusted.get(0);
        String body = confirmation(holder, mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), holder.key(), true);
        telegram.sent.clear();
        CountDownLatch gate = new CountDownLatch(1);
        telegram.gate = gate;
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            try {
                assertThat(requests.submit(() -> send(holder, "POST", "/api/v1/mini/confirmations/" + id(), body)
                        .statusCode()).get(5, TimeUnit.SECONDS)).isEqualTo(202);
                awaitSent(1);
                assertNothingIsHeld();
            } finally {
                gate.countDown();
                telegram.gate = null;
            }
        }
        Settled.await(messages);
    }

    // Confirmations follow the k of the stored shares

    @Test
    void aLowerKWithoutNewSharesStillNeedsTheConfirmationsThatOpenTheCapsule() {
        ready(3, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        settings(2);
        escalate();
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("k").asInt()).isEqualTo(3);
        confirmNow(trusted.get(0));
        confirmNow(trusted.get(1));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("confirmations").asInt()).isEqualTo(2);
        assertThat(state.path("state").asString()).as("two shares cannot open a capsule split with k = 3")
                .isEqualTo("AWAITING_CONFIRMATION");
        confirmNow(trusted.get(2));
        state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        runTo(instant(state, "waitingPeriodEndsAt"));
        assertThat(mini(recipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null).path("sealedShares"))
                .as("enough shares to rebuild the key").hasSize(3);
    }

    @Test
    void aCapsuleSplitWithALargerKIsNotReleasedToARecipientWithFewerShares() {
        ready(3, 0, true);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        settings(2);
        assertThat(releaseWithTwoSharesForTheSecondRecipient()).as("two shares, k = 3 of the capsule, 2 of the owner")
                .isEmpty();
        assertThat(mini(recipient, "GET", "/api/v1/mini/capsules", null, 200, null)).hasSize(1);
    }

    @Test
    void aCapsuleSplitWithASmallerKIsReleasedToARecipientWithEnoughShares() {
        ready(3, 0, true);
        settings(2);
        commit(2, 2);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        settings(3);
        assertThat(releaseWithTwoSharesForTheSecondRecipient()).as("two shares, k = 2 of the capsule, 3 of the owner")
                .hasSize(1);
        assertThat(mini(secondRecipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null)
                .path("sealedShares")).hasSize(2);
    }

    // A confirmation counts only from a person who can confirm every capsule

    @Test
    void aPersonWithSharesOfOnlySomeCapsulesDoesNotCount() {
        ready(2, 0);
        UUID resplit = capsule;
        UUID other = createCapsule(0);
        capsule = other;
        commit(1);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        trusted.add(person("TRUSTED_PERSON"));
        capsule = resplit;
        commit(2, 2);
        escalate();

        Holder added = trusted.get(2);
        JsonNode task = mini(added, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("capsules")).hasSize(1);
        confirm(added, task, clock.now().toString(), 202, null);
        assertThat(status(added)).isEqualTo("CONFIRMED");
        expectConfirmations(0, "AWAITING_CONFIRMATION");
        confirmNow(trusted.get(0));
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        mini(added, "DELETE", "/api/v1/mini/confirmations/" + id() + "?activationId="
                + task.path("activationId").asString(), null, 204, null);
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        confirm(added, task, clock.now().toString(), 202, null);
        confirmNow(trusted.get(1));
        expectConfirmations(2, "WAITING_PERIOD");

        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(mini(recipient, "GET", "/api/v1/mini/capsules/" + resplit, null, 200, null).path("sealedShares"))
                .as("the shares of the confirmation that did not count are stored").hasSize(3);
        assertThat(mini(recipient, "GET", "/api/v1/mini/capsules/" + other, null, 200, null).path("sealedShares"))
                .as("k shares of the capsule that was not split again").hasSize(2);
    }

    @Test
    void aPersonWithAReplacedKeyIsAskedOnlyForSharesSealedToItAndDoesNotCount() {
        ready(3, 0);
        settings(2);
        commit(2, 2);
        UUID resplit = capsule;
        capsule = createCapsule(0);
        commit(1, 2);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Holder replaced = replaceKey(trusted.get(0));
        verify(replaced);
        capsule = resplit;
        commit(3, 2);
        escalate();
        JsonNode task = mini(replaced, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("capsules")).as("the other share is sealed to the old key").hasSize(1);
        assertThat(task.path("capsules").get(0).path("capsuleId").asString()).isEqualTo(resplit.toString());
        confirm(replaced, task, clock.now().toString(), 202, null);
        expectConfirmations(0, "AWAITING_CONFIRMATION");
        confirmNow(trusted.get(1));
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        confirmNow(trusted.get(2));
        expectConfirmations(2, "WAITING_PERIOD");
    }

    @Test
    void aCountedConfirmationStaysWhenThePersonsKeyIsReplaced() {
        ready(2, 0);
        armAndEscalate();
        Holder first = trusted.get(0);
        JsonNode task = mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        String sealed = confirm(first, task, clock.now().toString(), 202, null);
        Holder replaced = replaceKey(first);
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        mini(replaced, "GET", "/api/v1/mini/confirmations/" + id(), null, 404, "NOT_FOUND");
        confirm(replaced, task, clock.now().toString(), 404, "NOT_FOUND");
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        confirmNow(trusted.get(1));
        expectConfirmations(2, "WAITING_PERIOD");
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(shares()).as("the share that counted is kept").hasSize(2).contains(sealed);
    }

    @Test
    void theProcessWaitsForTheOwnerWhenTooFewPersonsCanStillConfirm() {
        ready(2, 0);
        armAndEscalate();
        mini(replaceKey(trusted.get(0)), "GET", "/api/v1/mini/confirmations/" + id(), null, 404, "NOT_FOUND");
        confirmNow(trusted.get(1));
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        moveTo(clock.now().plus(Duration.ofDays(30)));
        expectConfirmations(1, "AWAITING_CONFIRMATION");
        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        assertThat(jdbc.sql("select count(*) from confirmation where owner_id = ?").param(id())
                .query(Integer.class).single()).isZero();
    }

    @Test
    void aWithdrawalAfterTheReleaseIsRefusedAndKeepsTheShares() {
        ready(2, 0);
        armAndEscalate();
        Holder first = trusted.get(0);
        String activationId = mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null)
                .path("activationId").asString();
        confirmNow(first);
        confirmNow(trusted.get(1));
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(shares()).hasSize(2);
        mini(first, "DELETE", "/api/v1/mini/confirmations/" + id() + "?activationId=" + activationId, null, 409,
                "WAITING_PERIOD");
        assertThat(shares()).as("the capsule can still be opened").hasSize(2);
    }

    @Test
    void anOwnerWhoNoLongerExistsIsNotFound() {
        ready(1, 0);
        armAndEscalate();
        Holder holder = trusted.get(0);
        String path = "/api/v1/mini/confirmations/" + id();
        JsonNode task = mini(holder, "GET", path, null, 200, null);
        String body = confirmation(holder, task, clock.now().toString(), holder.key(), true);
        jdbc.sql("delete from owner where id = ?").param(id()).update();
        mini(holder, "GET", path, null, 404, "NOT_FOUND");
        mini(holder, "POST", path, body, 404, "NOT_FOUND");
        mini(holder, "DELETE", path + "?activationId=" + task.path("activationId").asString(), null, 404, "NOT_FOUND");
    }

    // The waiting period and the release (FR-ACT-09, FR-ACT-11, FR-ACT-15, FR-NOT-06)

    @Test
    void theReleaseGivesTheRecipientTheSharesAndTheContentAfterTheDelay() {
        ready(1, 30);
        armAndEscalate();
        Holder holder = trusted.get(0);
        JsonNode task = mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        String sealed = confirm(holder, task, clock.now().toString(), 202, null);
        Instant end = instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt");
        assertThat(mini(recipient, "GET", "/api/v1/mini/capsules", null, 200, null)).isEmpty();

        runTo(end);
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString()).isEqualTo("RELEASED");
        JsonNode listed = mini(recipient, "GET", "/api/v1/mini/capsules", null, 200, null).get(0);
        assertThat(listed.path("status").asString()).isEqualTo("SCHEDULED");
        assertThat(listed.has("encryptedTitle")).isFalse();
        assertThat(instant(listed, "availableFrom")).isEqualTo(end.plus(Duration.ofDays(30)));
        mini(recipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 403, "NOT_AVAILABLE");
        owner.problem(409, "RELEASED", "POST", "/api/v1/activation/check-in", null);

        telegram.sent.clear();
        moveTo(end.plus(Duration.ofDays(30)));
        assertThat(lastTo(recipient.telegramUserId()).getText())
                .isEqualTo("MURA: вам доступна капсула. Её оставил человек по имени Алексей. Откройте приложение, "
                        + "чтобы её увидеть.");
        assertThat(mini(recipient, "GET", "/api/v1/mini/capsules", null, 200, null).get(0).path("status").asString())
                .isEqualTo("AVAILABLE");
        assertThat(status(recipient)).isEqualTo("CAPSULES_AVAILABLE");
        JsonNode keys = mini(recipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null);
        assertThat(keys.path("sealedShares").get(0).asString()).isEqualTo(sealed);
        // The Mini App downloads without an Accept header of its own, so fetch sends */*.
        HttpResponse<String> content = TestHttp.send("GET",
                "http://127.0.0.1:" + port + "/api/v1/mini/capsules/" + capsule + "/content", null,
                InitDataAuthenticator.HEADER, TestInitData.of(recipient.telegramUserId(), clock.now()),
                "Accept", "*/*");
        assertThat(content.statusCode()).isEqualTo(200);
        assertThat(content.body()).isEqualTo(CONTENT);
        assertThat(content.headers().firstValue("X-DL-Key-Version")).hasValue("1");
        mini(trusted.get(0), "GET", "/api/v1/mini/capsules/" + capsule, null, 404, "NOT_FOUND");
    }

    @Test
    void withoutAConfirmedNoticeTheWaitingPeriodPausesAndStartsAgain() {
        ready(1, 0);
        armAndEscalate();
        Holder holder = trusted.get(0);
        telegram.accepting = false;
        emails.accepting = false;
        confirm(holder, mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();

        moveTo(clock.now().plus(Duration.ofDays(30)));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .as("thirty days without a confirmed notice never release").isEqualTo("WAITING_PERIOD");

        telegram.accepting = true;
        moveTo(clock.now().plus(Duration.ofHours(1)));
        state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("deliveryFault").asBoolean()).isFalse();
        assertThat(instant(state, "waitingPeriodEndsAt")).as("the full waiting period again")
                .isEqualTo(clock.now().plus(Duration.ofDays(7)));
    }

    @Test
    void aRecipientWithoutKSharesOfTheirOwnGetsNothing() {
        ready(2, 0, true);
        armAndEscalate();
        Holder first = trusted.get(0);
        confirm(first, mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        jdbc.sql("update contact set key_lost = true where id = (select contact_id from person where id = ?)")
                .param(secondRecipient.personId()).update();
        Holder second = trusted.get(1);
        JsonNode task = mini(second, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("blockedRecipients").get(0).path("recipientId").asString())
                .isEqualTo(secondRecipient.personId().toString());
        confirm(second, task, clock.now().toString(), 202, null);
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString()).isEqualTo("RELEASED");

        JsonNode keys = mini(recipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null);
        assertThat(keys.path("sealedShares")).hasSize(2);
        assertThat(mini(secondRecipient, "GET", "/api/v1/mini/capsules", null, 200, null))
                .as("one share is not enough to rebuild the key (review of #63)").isEmpty();
        mini(secondRecipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 404, "NOT_FOUND");
    }

    @Test
    void aRecipientsNoticeIsTriedAgainUntilAChannelTakesIt() {
        ready(1, 0);
        armAndEscalate();
        Holder holder = trusted.get(0);
        confirm(holder, mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        Instant end = instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt");
        telegram.accepting = false;
        runTo(end);
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .as("the owner's email confirms the notices").isEqualTo("RELEASED");
        telegram.accepting = true;
        telegram.sent.clear();
        moveTo(end.plus(Duration.ofHours(1)));
        assertThat(lastTo(recipient.telegramUserId()).getText()).startsWith("MURA: вам доступна капсула.");
        telegram.sent.clear();
        moveTo(end.plus(Duration.ofHours(3)));
        assertThat(telegram.sent.stream().filter(message -> message.getChatId()
                .equals(Long.toString(recipient.telegramUserId())))).as("told once").isEmpty();
    }

    // The server was down (section 13.4): that time does not count against the owner

    @Test
    void anOutageOverTheWaitingPeriodStartsTheFullPeriodAgain() {
        Instant end = waiting();
        emails.sent.clear();
        moveTo(end.plus(Duration.ofDays(1)));
        expectWaitingUntil(clock.now().plus(Duration.ofDays(7)));
        assertThat(emails.to("owner-" + id() + "@example.kz")).as("one fresh notice with the new end")
                .singleElement().satisfies(notice -> assertThat(notice.text()).contains(clock.now()
                        .plus(Duration.ofDays(7)).atZone(ALMATY).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))));

        Instant secondEnd = clock.now().plus(Duration.ofDays(7));
        runTo(secondEnd.minusSeconds(1));
        expectWaitingUntil(secondEnd);
        runTo(secondEnd);
        assertThat(state()).isEqualTo("RELEASED");
    }

    @Test
    void anOutageOverTheEndOnlyStartsTheFullPeriodAgainAndTheOwnerCanCancel() {
        Instant end = waiting();
        runTo(end.minusSeconds(1));
        moveTo(end.plus(Duration.ofHours(1)).plusSeconds(1));
        expectWaitingUntil(clock.now().plus(Duration.ofDays(7)));
        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        assertThat(state()).isEqualTo("ACTIVE");
    }

    @Test
    void anOutageOfAnHourChangesNothing() {
        Instant end = waiting();
        moveTo(end.minus(Duration.ofDays(6)).plus(Duration.ofHours(1)));
        expectWaitingUntil(end);
        runTo(end.minusSeconds(1));
        moveTo(end.plus(Duration.ofHours(1)));
        assertThat(state()).isEqualTo("RELEASED");
    }

    /**
     * The owner cancelled after the last backup, then the database was restored: the cancellation is lost, so the old
     * end must not release, neither before it is due nor within the hour in which an event is not late.
     */
    @ParameterizedTest
    @ValueSource(ints = {-5, 5, 60})
    void afterARestoreTheOwnerGetsAFreshNoticeAndTheFullPeriod(int minutesAfterTheOldEnd) throws IOException {
        Instant end = waiting();
        runTo(end.minus(Duration.ofMinutes(10)));
        restoreAfter(() -> owner.expect(200, "POST", "/api/v1/activation/cancel",
                "{\"authKey\":\"" + b64(authKey) + "\"}"));
        emails.sent.clear();
        moveTo(end.plus(Duration.ofMinutes(minutesAfterTheOldEnd)));
        expectWaitingUntil(clock.now().plus(Duration.ofDays(7)));
        assertThat(emails.sent).as("the fresh notice").hasSize(1);
        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        assertThat(state()).isEqualTo("ACTIVE");
    }

    @Test
    void afterARestoreNothingIsReleasedBeforeAChannelTookTheNotice() throws IOException {
        Instant end = waiting();
        runTo(end.minus(Duration.ofMinutes(10)));
        restoreAfter(() -> { });
        telegram.accepting = false;
        emails.accepting = false;
        moveTo(end.plus(Duration.ofMinutes(5)));
        moveTo(end.plus(Duration.ofDays(3)));
        assertThat(state()).isEqualTo("WAITING_PERIOD");
        emails.accepting = true;
        moveTo(clock.now().plus(Duration.ofHours(1)));
        Instant fresh = clock.now().plus(Duration.ofDays(7));
        expectWaitingUntil(fresh);
        runTo(fresh);
        assertThat(state()).as("the full period ended without a cancellation").isEqualTo("RELEASED");
    }

    @ParameterizedTest
    @ValueSource(ints = {-5, 5, 60})
    void afterARestoreTheFinalCheckInIsSentAgainBeforeAnybodyIsAsked(int minutesAfterTheOldEnd) throws IOException {
        ready(1, 0);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Instant sent = clock.now().atZone(ALMATY).toLocalDate().plusDays(4).atTime(LocalTime.of(10, 0))
                .atZone(ALMATY).toInstant();
        runTo(sent.plus(Duration.ofMinutes(50)));
        assertThat(state()).isEqualTo("CHECK_IN_PENDING");
        restoreAfter(() -> owner.expect(200, "POST", "/api/v1/activation/check-in", null));
        moveTo(sent.plus(Duration.ofMinutes(60 + minutesAfterTheOldEnd)));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).as("nobody is asked").isEqualTo("CHECK_IN_PENDING");
        assertThat(instant(state, "nextCheckInAt")).isEqualTo(sent.plus(Duration.ofDays(1)));
    }

    /**
     * The process of this owner is copied, the action happens, and the copy comes back with the real script of a
     * restore. Views limit the script to this owner, because other test classes use the same database.
     */
    private void restoreAfter(Runnable lost) throws IOException {
        String script = Files.readString(Path.of("../../deploy/backup/after-restore.sql"));
        JdbcTemplate database = new JdbcTemplate(dataSource);
        List<String> tables = List.of("activation_process", "confirmation", "confirmation_share");
        String mine = " where owner_id = '" + id() + "'";
        database.execute("create schema restored");
        try {
            tables.forEach(table -> database.execute(
                    "create table restored.copy_" + table + " as select * from " + table + mine));
            lost.run();
            StringBuilder restore = new StringBuilder("begin;");
            tables.reversed().forEach(table -> restore.append("delete from " + table + mine + ";"));
            tables.forEach(table -> restore.append(
                    "insert into " + table + " select * from restored.copy_" + table + ";"));
            database.execute(restore + "create view restored.activation_process as select * from public.activation_process"
                    + mine + "; set local search_path = restored, public;" + script + "commit;");
        } finally {
            database.execute("drop schema restored cascade");
        }
    }

    @Test
    void aLateNoticeThatNoChannelTakesPausesTheCountdown() {
        Instant end = waiting();
        telegram.accepting = false;
        emails.accepting = false;
        moveTo(end.plus(Duration.ofDays(1)));
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
        emails.accepting = true;
        moveTo(clock.now().plus(Duration.ofHours(1)));
        expectWaitingUntil(clock.now().plus(Duration.ofDays(7)));
    }

    /** One trusted person confirmed and the first notice was accepted; when the waiting period ends. */
    private Instant waiting() {
        ready(1, 0);
        armAndEscalate();
        confirmNow(trusted.get(0));
        return clock.now().plus(Duration.ofDays(7));
    }

    private void expectWaitingUntil(Instant end) {
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(instant(state, "waitingPeriodEndsAt")).isEqualTo(end);
    }

    private String state() {
        return owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString();
    }

    // Cancellation (FR-ACT-10, FR-CRY-18)

    @Test
    void aCancellationDeletesTheConfirmationsTellsTrustedPersonsAndNeedsNewKeys() {
        ready(1, 0);
        armAndEscalate();
        Holder holder = trusted.get(0);
        confirm(holder, mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        telegram.sent.clear();

        owner.expect(200, "POST", "/api/v1/activation/cancel", "{\"authKey\":\"" + b64(authKey) + "\"}");
        assertThat(jdbc.sql("select count(*) from confirmation_share where owner_id = ?").param(id())
                .query(Integer.class).single()).isZero();
        assertThat(lastTo(holder.telegramUserId()).getText())
                .isEqualTo("MURA: Алексей отменяет процесс, подтверждение больше не нужно.");
        JsonNode state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(state.path("rekeyRequired").asBoolean()).isTrue();

        Instant scheduled = clock.now().atZone(ALMATY).toLocalDate().plusDays(1).atTime(LocalTime.of(10, 0))
                .atZone(ALMATY).toInstant();
        runTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .as("no new activation with the old capsule keys").isEqualTo("CHECK_IN_PENDING");

        owner.expect(200, "POST", "/api/v1/activation/check-in", null);
        owner.problem(409, "REKEY_REQUIRED", "PUT", "/api/v1/capsules/" + capsule + "/shares", shareSet(1, null, 1));
        commit(2);
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", shareSet(2, null, 1));
        state = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(state.path("rekeyRequired").asBoolean()).as("every capsule has a new key version").isFalse();
    }

    // Deleting the account (FR-OWN-11)

    @Test
    void deletingTheAccountDeletesEveryRowOfTheOwner() {
        UUID both = UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"TRUSTED_PERSON\","
                + "\"RECIPIENT\"],\"name\":\"Данияр\",\"phone\":\"+7705" + ThreadLocalRandom.current()
                .nextInt(1_000_000, 10_000_000) + "\"}").path("personId").asString());
        ready(1, 30, true);
        armAndEscalate();
        Holder holder = trusted.get(0);
        confirm(holder, mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString()).isEqualTo("RELEASED");
        owner.expect(201, "POST", "/api/v1/account/telegram-link", null);
        owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"+77070000001\"}");
        jdbc.sql("insert into owner_phone (owner_id, phone, verified_at) values (?, '+77070000002', now())")
                .param(id()).update();
        // The owner's clock exists only in the demo profile; its row is what the demo would write.
        jdbc.sql("insert into owner_clock (owner_id, moved_micros) values (?, 0)").param(id()).update();
        jdbc.sql("insert into rekey_baseline (owner_id, capsule_id, key_version) values (?, ?, 1)")
                .params(id(), capsule).update();

        jdbc.sql("insert into share_report (capsule_id, recipient_id, reported_at) values (?, ?, now())")
                .params(capsule, recipient.personId()).update();
        jdbc.sql("insert into share_request (capsule_id, recipient_id, person_id, requested_at) values (?, ?, ?, now())")
                .params(capsule, recipient.personId(), holder.personId()).update();
        jdbc.sql("insert into share_notice (owner_id, person_id, sent_at) values (?, ?, now()), (?, null, now())")
                .params(id(), holder.personId(), id()).update();
        long answer = jdbc.sql("insert into share_answer (owner_id, activation_id, person_id, issued_at, signature) "
                + "values (?, ?, ?, '2026-12-24T09:00:00Z', ?) returning id")
                .params(id(), UUID.randomUUID(), holder.personId(), TestOwners.bytes(64)).query(Long.class).single();
        jdbc.sql("insert into share_answer_item (answer_id, position, capsule_id, recipient_id, key_version, "
                + "sealed_share) values (?, 0, ?, ?, 1, ?)")
                .params(answer, capsule, recipient.personId(), TestOwners.bytes(80)).update();

        jdbc.sql("insert into confirmation_notice (owner_id, person_id, activation_id, told, sent_at) "
                + "values (?, ?, ?, 'CONFIRMED', now())").params(id(), holder.personId(), UUID.randomUUID()).update();
        jdbc.sql("insert into confirmation_request (person_id, owner_id, activation_id, message_id, again_at) "
                + "values (?, ?, ?, ?, now())")
                .params(holder.personId(), id(), UUID.randomUUID(), UUID.randomUUID()).update();

        UUID ownerId = id();
        List<UUID> persons = jdbc.sql("select id from person where owner_id = ?").param(ownerId).query(UUID.class)
                .list();
        assertThat(persons).contains(both, holder.personId(), recipient.personId(), secondRecipient.personId());
        List<UUID> capsules = List.of(capsule);
        List<String> tables = ownerTables();
        // Every table that can hold a row of the owner holds one now, so the check below proves something. The one
        // exception is a registration before its confirmation: confirming it creates the owner and deletes the row.
        List<String> empty = tables.stream().filter(table -> rowsOf(table, ownerId, persons, capsules) == 0)
                .toList();
        assertThat(empty).as("tables without a row of this owner before the deletion")
                .containsExactlyInAnyOrder("pending_registration");

        owner.expect(204, "DELETE", "/api/v1/account", "{\"authKey\":\"" + b64(authKey) + "\"}");
        for (String table : tables) {
            assertThat(rowsOf(table, ownerId, persons, capsules)).as(table).isZero();
        }
        // The scheduled notice of the deleted capsule finds nothing to do and tells nobody.
        telegram.sent.clear();
        emails.sent.clear();
        clock.tick(Duration.ofDays(31));
        dueEvents.processDue();
        assertThat(telegram.sent).isEmpty();
        assertThat(emails.sent).isEmpty();
    }

    // A released capsule that no k of its shares open (FR-CRY-15)

    @Test
    void afterAReportOfEveryShareThePersonsWhoCanSendANewOneAreAskedAndTheirSharesReachTheRecipient() {
        releasedByTwoOfThree(false);
        List<String> before = shares();
        int counted = owner.expect(200, "GET", "/api/v1/activation", null).path("confirmations").asInt();
        telegram.sent.clear();
        emails.sent.clear();

        assertThat(report(before)).isEqualTo("REQUESTED");
        for (Holder holder : trusted) {
            assertThat(lastTo(holder.telegramUserId()).getText())
                    .startsWith("MURA: получатель не может открыть капсулу, которую оставил человек по имени Алексей:")
                    .doesNotContain("Айгерим");
            assertThat(status(holder)).isEqualTo("SHARE_REQUESTED");
        }
        assertThat(emails.to(email()).getLast().subject()).isEqualTo("MURA: получатель не смог открыть капсулу");
        assertThat(emails.to(email()).getLast().text()).doesNotContain("Айгерим");
        assertThat(lastTo(ownerTelegram()).getText()).startsWith("MURA: получатель не смог открыть капсулу");
        assertThat(shares()).as("a report deletes nothing").isEqualTo(before);

        Holder third = trusted.get(2);
        JsonNode task = mini(third, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("afterRelease").asBoolean()).isTrue();
        mini(third, "POST", "/api/v1/mini/confirmations/" + id(), confirmation(third, task, clock.now().toString(),
                new Ed25519PrivateKeyParameters(RANDOM), true), 422, "SIGNATURE_INVALID");
        mini(third, "POST", "/api/v1/mini/confirmations/" + id(), confirmation(third, task, clock.now().toString(),
                third.key(), false), 422, "ITEMS_MISMATCH");
        assertThat(shares()).isEqualTo(before);
        telegram.sent.clear();
        String added = confirm(third, task, clock.now().toString(), 202, null);
        assertThat(shares()).hasSize(3).containsAll(before).contains(added);
        assertThat(lastTo(recipient.telegramUserId()).getText())
                .startsWith("MURA: для капсулы пришла новая часть ключа.").doesNotContain("Алексей", "Айгерим");
        assertThat(status(third)).isEqualTo("ACCEPTED");
        mini(third, "GET", "/api/v1/mini/confirmations/" + id(), null, 409, "NOT_AWAITING_CONFIRMATION");
        confirm(third, task, clock.now().toString(), 409, "NOT_AWAITING_CONFIRMATION");

        Holder first = trusted.get(0);
        String replaced = confirm(first, mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        assertThat(shares()).as("one share per person, the new one").hasSize(3).contains(added, replaced);
        assertThat(shares().stream().filter(before::contains)).as("the second person has not answered").hasSize(1);

        expectConfirmations(counted, "RELEASED");
        List<String> types = new ArrayList<>();
        owner.expect(200, "GET", "/api/v1/activation/history", null).forEach(line -> types.add(line.path("type")
                .asString()));
        assertThat(types).contains("SHARES_REQUESTED", "SHARE_SENT");
    }

    @Test
    void aShareNobodyReportedIsNotAskedForAgain() {
        releasedByTwoOfThree(false);
        Holder good = trusted.get(0);
        String bad = shareOf(trusted.get(1));
        assertThat(report(List.of(bad))).isEqualTo("REQUESTED");
        assertThat(status(good)).isEqualTo("ACCEPTED");
        mini(good, "GET", "/api/v1/mini/confirmations/" + id(), null, 409, "NOT_AWAITING_CONFIRMATION");
        assertThat(status(trusted.get(1))).isEqualTo("SHARE_REQUESTED");
        assertThat(status(trusted.get(2))).isEqualTo("SHARE_REQUESTED");
    }

    @Test
    void onlyTheRecipientWhoReportedGetsNewShares() {
        releasedByTwoOfThree(true);
        JsonNode others = mini(secondRecipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null)
                .path("sealedShares");
        report(shares());
        Holder first = trusted.get(0);
        JsonNode task = mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("capsules").get(0).path("recipients")).hasSize(1);
        assertThat(task.path("capsules").get(0).path("recipients").get(0).path("recipientId").asString())
                .isEqualTo(recipient.personId().toString());
        telegram.sent.clear();
        confirm(first, task, clock.now().toString(), 202, null);
        assertThat(telegram.sent).hasSize(1);
        assertThat(mini(secondRecipient, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null)
                .path("sealedShares")).isEqualTo(others);
    }

    @Test
    void theRecipientLearnsWhenTooFewPersonsAreLeft() {
        releasedByTwoOfThree(false);
        List<String> all = shares();
        String bad = shareOf(trusted.get(1));
        replaceKey(trusted.get(1));
        jdbc.sql("update contact set key_lost = true where telegram_user_id = ?")
                .param(trusted.get(2).telegramUserId()).update();
        telegram.sent.clear();
        emails.sent.clear();
        assertThat(report(List.of(bad))).as("one good share, nobody who could send the second")
                .isEqualTo("NOT_ENOUGH_PERSONS");
        assertThat(telegram.sent).isEmpty();
        assertThat(emails.sent).isEmpty();
        assertThat(report(all)).as("not counted; the first can send again, and the share of the second may be good")
                .isEqualTo("REQUESTED");
        assertThat(status(trusted.get(0))).isEqualTo("SHARE_REQUESTED");
        assertThat(status(trusted.get(1))).as("the new key cannot open the share").isEqualTo("ACCEPTED");
    }

    @Test
    void aPersonWhoseShareIsSealedToAnEarlierKeyIsNotAsked() {
        ready(3, 0);
        settings(2);
        commit(2, 2);
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        Holder replaced = replaceKey(trusted.get(2));
        verify(replaced);
        escalate();
        confirmNow(trusted.get(0));
        confirmNow(trusted.get(1));
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        telegram.sent.clear();
        assertThat(report(shares())).isEqualTo("REQUESTED");
        assertThat(telegram.sent).extracting(SendMessage::getChatId).containsExactlyInAnyOrder(
                Long.toString(trusted.get(0).telegramUserId()), Long.toString(trusted.get(1).telegramUserId()),
                Long.toString(ownerTelegram()));
        assertThat(status(replaced)).isEqualTo("ACCEPTED");
    }

    @Test
    void theGoodSharesAndThePersonsToAskMustReachK() {
        ready(3, 0);
        armAndEscalate();
        trusted.forEach(this::confirmNow);
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        String first = shareOf(trusted.get(0));
        String second = shareOf(trusted.get(1));
        replaceKey(trusted.get(0));
        assertThat(report(List.of(first, second))).as("k = 3: one good share and one person")
                .isEqualTo("NOT_ENOUGH_PERSONS");
        assertThat(report(List.of(second))).as("two good shares and one person").isEqualTo("REQUESTED");
    }

    @Test
    void aReportIsLimitedToOneADayAndFiveInThirtyDays() {
        releasedByTwoOfThree(false);
        for (int i = 0; i < 5; i++) {
            assertThat(report(shares())).isEqualTo("REQUESTED");
            HttpResponse<String> tooEarly = send(recipient, "POST", reports(), body(shares()));
            assertThat(tooEarly.statusCode()).isEqualTo(i < 4 ? 429 : 409);
            if (i < 4) {
                assertThat(tooEarly.headers().firstValue("Retry-After")).hasValue("86400");
            }
            clock.tick(Duration.ofHours(24));
        }
        clock.tick(Duration.ofDays(25).minusSeconds(1));
        mini(recipient, "POST", reports(), body(shares()), 409, "REPORT_LIMIT");
        clock.tick(Duration.ofSeconds(1));
        assertThat(report(shares())).as("30 days after the first").isEqualTo("REQUESTED");
        clock.tick(Duration.ofHours(23));
        assertThat(send(recipient, "POST", reports(), body(shares())).statusCode()).isIn(409, 429);
    }

    @Test
    void aReportNeedsTheRecipientsOwnCurrentSharesAndAVerifiedKey() {
        releasedByTwoOfThree(false);
        String unknown = b64(TestOwners.bytes(80));
        mini(recipient, "POST", reports(), body(List.of(shares().getFirst(), unknown)), 409, "SHARES_CHANGED");
        mini(recipient, "POST", reports(), "{\"sealedShares\":[]}", 422, "INVALID");
        mini(recipient, "POST", reports(), "{\"sealedShares\":[null]}", 422, "INVALID");
        mini(recipient, "POST", reports(), body(List.of(shares().getFirst(), shares().getFirst())), 422, "INVALID");
        mini(trusted.get(0), "POST", reports(), body(shares()), 404, "NOT_FOUND");
        String body = body(shares());
        mini(replaceKey(recipient), "POST", reports(), body, 409, "KEY_NOT_VERIFIED");
        assertThat(jdbc.sql("select count(*) from share_request where capsule_id = ?").param(capsule)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void theDayBetweenReportsIsRealTimeAlsoWhenTheDemoRunsFaster() {
        releasedByTwoOfThree(false);
        report(shares());
        business.lead(Duration.ofDays(40));
        try {
            assertThat(send(recipient, "POST", reports(), body(shares())).statusCode()).isEqualTo(429);
        } finally {
            business.lead(Duration.ZERO);
        }
    }

    @Test
    void reportsThatAskNobodyAreLimitedToTwentyAnHour() {
        releasedByTwoOfThree(false);
        String unknown = body(List.of(b64(TestOwners.bytes(80))));
        for (int i = 0; i < 20; i++) {
            mini(recipient, "POST", reports(), unknown, 409, "SHARES_CHANGED");
        }
        assertThat(send(recipient, "POST", reports(), unknown).statusCode()).isEqualTo(429);
    }

    @Test
    void aReportWaitsForTheOwnerLock() throws Exception {
        releasedByTwoOfThree(false);
        String body = body(shares());
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            Future<Integer> report = transaction.execute(status -> {
                jdbc.sql("select id from owner where id = ? for update").param(id()).query(UUID.class).single();
                Future<Integer> waiting = requests.submit(() -> send(recipient, "POST", reports(), body).statusCode());
                try {
                    // In a session of its own: within a transaction the list of sessions does not change.
                    requests.submit(() -> {
                        BlockedSessions.await(jdbc, 1);
                        return null;
                    }).get();
                } catch (InterruptedException | ExecutionException failed) {
                    throw new IllegalStateException(failed);
                }
                // The share that is reported was replaced while the report waited.
                jdbc.sql("update confirmation_share set sealed_share = ? where recipient_id = ?")
                        .params(TestOwners.bytes(80), recipient.personId()).update();
                return waiting;
            });
            assertThat(report.get()).as("SHARES_CHANGED").isEqualTo(409);
        }
    }

    /** Telegram answers nobody: the requests are stored and visible, and nothing is locked or connected. */
    @Test
    void messagesGoAfterTheCommitAndASlowTelegramHoldsNothing() throws Exception {
        releasedByTwoOfThree(false);
        List<String> before = shares();
        telegram.sent.clear();
        CountDownLatch gate = new CountDownLatch(1);
        telegram.gate = gate;
        try (ExecutorService requests = Executors.newSingleThreadExecutor()) {
            try {
                assertThat(requests.submit(() -> send(recipient, "POST", reports(), body(before)).statusCode())
                        .get(5, TimeUnit.SECONDS)).isEqualTo(200);
                awaitSent(3);
                assertNothingIsHeld();
                Holder first = trusted.get(0);
                assertThat(TestHttp.json(send(first, "GET", "/api/v1/mini/me", null)).toString())
                        .contains("SHARE_REQUESTED");
                JsonNode task = TestHttp.json(send(first, "GET", "/api/v1/mini/confirmations/" + id(), null));
                String answer = confirmation(first, task, clock.now().toString(), first.key(), true);
                assertThat(requests.submit(() -> send(first, "POST", "/api/v1/mini/confirmations/" + id(), answer)
                        .statusCode()).get(5, TimeUnit.SECONDS)).isEqualTo(202);
                assertNothingIsHeld();
                assertThat(TestHttp.json(send(recipient, "GET", "/api/v1/mini/capsules/" + capsule, null))
                        .path("sealedShares").toString()).as("before the recipient is told")
                        .contains(JSON.readTree(answer).path("items").get(0).path("sealedShare").asString());
            } finally {
                gate.countDown();
                telegram.gate = null;
            }
        }
        Settled.await(messages);
        assertThat(telegram.to(recipient.telegramUserId())).hasSize(1);
    }

    @Test
    void aPersonGetsOneMessageADayForAnOwnerWhateverTheNumberOfCapsules() {
        List<UUID> capsules = releasedCapsules(4);
        Holder answering = trusted.get(0);
        Holder silent = trusted.get(1);
        telegram.sent.clear();
        emails.sent.clear();
        for (UUID each : capsules.subList(0, 3)) {
            capsule = each;
            assertThat(report(shares())).isEqualTo("REQUESTED");
            clock.tick(Duration.ofMinutes(1));
        }
        for (Holder holder : trusted) {
            assertThat(telegram.to(holder.telegramUserId())).hasSize(1);
        }
        assertThat(emails.to(email())).hasSize(1);
        assertThat(telegram.to(ownerTelegram())).hasSize(1);
        JsonNode task = mini(answering, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("capsules")).as("one answer covers them all").hasSize(3);
        confirm(answering, task, clock.now().toString(), 202, null);

        clock.tick(Duration.ofHours(23));
        sendWaiting();
        assertThat(telegram.to(silent.telegramUserId())).as("less than a day later").hasSize(1);
        clock.tick(Duration.ofHours(1));
        sendWaiting();
        sendWaiting();
        assertThat(telegram.to(silent.telegramUserId())).as("for the later reports, once").hasSize(2);
        assertThat(telegram.to(answering.telegramUserId())).as("nothing is open").hasSize(1);
        assertThat(emails.to(email())).hasSize(2);
        clock.tick(Duration.ofDays(3));
        sendWaiting();
        assertThat(telegram.to(silent.telegramUserId())).as("no reminders without a new report").hasSize(2);
        assertThat(emails.to(email())).hasSize(2);

        // An answered person is told of a later request too, but not on the same day.
        capsule = capsules.get(0);
        report(shares());
        assertThat(telegram.to(answering.telegramUserId())).hasSize(2);
        confirm(answering, mini(answering, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
        clock.tick(Duration.ofHours(1));
        capsule = capsules.get(3);
        report(shares());
        assertThat(telegram.to(answering.telegramUserId())).hasSize(2);
        assertThat(status(answering)).isEqualTo("SHARE_REQUESTED");
        clock.tick(Duration.ofHours(23));
        sendWaiting();
        assertThat(telegram.to(answering.telegramUserId())).hasSize(3);
    }

    /** A restart or a full queue: the request is stored, and the next run of the job sends the message. */
    @Test
    void aMessageThatWasNotSentGoesWithTheNextRunOfTheJob() {
        releasedByTwoOfThree(false);
        telegram.sent.clear();
        emails.sent.clear();
        messages.stop();
        try {
            assertThat(report(shares())).isEqualTo("REQUESTED");
        } finally {
            messages.start();
        }
        assertThat(telegram.sent).isEmpty();
        assertThat(status(trusted.get(0))).isEqualTo("SHARE_REQUESTED");
        sendWaiting();
        for (Holder holder : trusted) {
            assertThat(telegram.to(holder.telegramUserId())).hasSize(1);
        }
        assertThat(emails.to(email())).hasSize(1);
        sendWaiting();
        assertThat(emails.to(email())).hasSize(1);
    }

    /** Telegram, SMS and email fail for a while: tried again every hour, until one message was accepted. */
    @Test
    void aMessageNoChannelAcceptedIsTriedAgainEveryHourUntilOneIsAccepted() {
        releasedByTwoOfThree(false);
        telegram.sent.clear();
        emails.sent.clear();
        telegram.accepting = false;
        emails.accepting = false;
        assertThat(report(shares())).isEqualTo("REQUESTED");
        clock.tick(Duration.ofMinutes(59));
        sendWaiting();
        expectMessages(1);
        clock.tick(Duration.ofMinutes(1));
        sendWaiting();
        sendWaiting();
        expectMessages(2);
        clock.tick(Duration.ofDays(6).plusHours(22));
        sendWaiting();
        expectMessages(3);
        telegram.accepting = true;
        emails.accepting = true;
        clock.tick(Duration.ofMinutes(59));
        report(shares());
        expectMessages(3);
        clock.tick(Duration.ofMinutes(1));
        sendWaiting();
        expectMessages(4);
        clock.tick(Duration.ofHours(23));
        sendWaiting();
        expectMessages(4);
        clock.tick(Duration.ofHours(1));
        report(shares());
        expectMessages(5);
    }

    @Test
    void aMessageIsGivenUpSevenDaysAfterTheReport() {
        releasedByTwoOfThree(false);
        telegram.sent.clear();
        emails.sent.clear();
        telegram.accepting = false;
        emails.accepting = false;
        report(shares());
        clock.tick(Duration.ofDays(7).minusSeconds(1));
        sendWaiting();
        expectMessages(2);
        clock.tick(Duration.ofHours(1));
        sendWaiting();
        expectMessages(2);
    }

    /** The business clock of a demo, far ahead, does not shorten the 24 hours between messages. */
    @Test
    void theDayBetweenMessagesIsRealTimeAlsoWhenTheDemoRunsFaster() {
        List<UUID> capsules = releasedCapsules(2);
        telegram.sent.clear();
        emails.sent.clear();
        report(shares());
        expectMessages(1);
        business.lead(Duration.ofDays(2));
        try {
            capsule = capsules.get(0);
            report(shares());
            sendWaiting();
            expectMessages(1);
        } finally {
            business.lead(Duration.ZERO);
        }
    }

    /** Nor does it give up a message that still waits. */
    @Test
    void theSevenDaysOfAWaitingMessageAreRealTimeAlsoWhenTheDemoRunsFaster() {
        releasedByTwoOfThree(false);
        telegram.sent.clear();
        emails.sent.clear();
        messages.stop();
        try {
            report(shares());
        } finally {
            messages.start();
        }
        business.lead(Duration.ofDays(8));
        try {
            sendWaiting();
            expectMessages(1);
        } finally {
            business.lead(Duration.ZERO);
        }
    }

    /** With a slow Telegram the job must not fill the queue with the same messages every minute. */
    @Test
    void theJobWaitsWhileEarlierMessagesAreInTheQueue() {
        releasedByTwoOfThree(false);
        List<String> shares = shares();
        CountDownLatch gate = new CountDownLatch(1);
        telegram.gate = gate;
        try {
            assertThat(send(recipient, "POST", reports(), body(shares)).statusCode()).isEqualTo(200);
            int pending = messages.pending();
            assertThat(pending).as("three persons and the owner").isEqualTo(4);
            clock.tick(Duration.ofHours(24));
            jdbc.sql("update share_request set requested_at = requested_at + interval '1 day'").update();
            invalidShares.sendWaiting();
            assertThat(messages.pending()).isEqualTo(pending);
        } finally {
            gate.countDown();
            telegram.gate = null;
        }
        Settled.await(messages);
    }

    /** What stops earlier has a higher phase: requests and jobs must end before the queue takes no more messages. */
    @Test
    void theQueueStopsAfterTheJobsAndTheWebServer() {
        for (String earlier : List.of("webServerStartStop", "webServerGracefulShutdown", "quartzScheduler")) {
            assertThat(context.getBean(earlier.equals("quartzScheduler") ? "&" + earlier : earlier,
                    SmartLifecycle.class).getPhase()).as(earlier).isGreaterThan(messages.getPhase());
        }
    }

    /** The second report renews the requests, so its lost messages are found too; who cannot answer gets none. */
    @Test
    void theJobAlsoFindsARenewedRequestButTellsNobodyWhoCannotAnswer() {
        releasedByTwoOfThree(false);
        report(shares());
        clock.tick(Duration.ofHours(24));
        telegram.sent.clear();
        messages.stop();
        try {
            assertThat(report(shares())).isEqualTo("REQUESTED");
        } finally {
            messages.start();
        }
        replaceKey(trusted.get(2));
        telegram.sent.clear();
        sendWaiting();
        assertThat(telegram.to(trusted.get(0).telegramUserId())).hasSize(1);
        assertThat(telegram.to(trusted.get(1).telegramUserId())).hasSize(1);
        assertThat(telegram.to(trusted.get(2).telegramUserId())).isEmpty();
    }

    @Test
    void aPersonWhoDidNotAnswerIsAskedAgainAndOneWhoCannotAnswerIsNot() {
        releasedByTwoOfThree(false);
        String second = shareOf(trusted.get(1));
        report(shares());
        replaceKey(trusted.get(2));
        assertThat(status(trusted.get(2))).as("the new key cannot open the share").isEqualTo("ACCEPTED");
        clock.tick(Duration.ofHours(24));
        telegram.sent.clear();
        report(List.of(second));
        assertThat(telegram.to(trusted.get(0).telegramUserId())).as("not reported now, but still asked").hasSize(1);
        assertThat(telegram.to(trusted.get(1).telegramUserId())).hasSize(1);
        assertThat(telegram.to(trusted.get(2).telegramUserId())).isEmpty();
    }

    /** T-19: every signature the server keeps can be checked against the items it covers. */
    @Test
    void everyStoredSignatureCanBeCheckedAlsoAfterAPartialSecondAnswer() {
        releasedByTwoOfThree(true);
        Holder first = trusted.get(0);
        report(shares());
        mini(secondRecipient, "POST", reports(), body(sharesOf(secondRecipient)), 200, null);
        confirmNow(first);
        clock.tick(Duration.ofHours(24));
        report(shares());
        JsonNode task = mini(first, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null);
        assertThat(task.path("capsules").get(0).path("recipients")).as("only one pair is asked again").hasSize(1);
        List<String> others = sharesOf(secondRecipient);
        List<String> earlier = shares();
        confirm(first, task, clock.now().toString(), 202, null);
        assertThat(shares()).as("the newest answer counts").hasSameSizeAs(earlier).isNotEqualTo(earlier);
        assertThat(sharesOf(secondRecipient)).isEqualTo(others);

        assertThat(verified("select owner_id, activation_id, person_id, issued_at, signature, id as answer from "
                + "share_answer where person_id = ?", "select * from share_answer_item where answer_id = ? "
                + "order by position", first)).isEqualTo(2);
        assertThat(verified("select owner_id, activation_id, person_id, issued_at, signature, person_id as answer from "
                + "confirmation where person_id = ?", "select * from confirmation_share where person_id = ? "
                + "order by position", first)).isEqualTo(1);
    }

    /** How many stored answers there are; each must verify with the person's key. */
    private int verified(String answers, String itemsOf, Holder holder) {
        List<Map<String, Object>> rows = jdbc.sql(answers).param(holder.personId()).query().listOfRows();
        for (Map<String, Object> row : rows) {
            List<Confirmation.Item> items = jdbc.sql(itemsOf).param(row.get("answer")).query().listOfRows().stream()
                    .map(item -> new Confirmation.Item(item.get("capsule_id").toString(),
                            (Integer) item.get("key_version"), item.get("recipient_id").toString(),
                            (byte[]) item.get("sealed_share")))
                    .toList();
            assertThat(Signatures.verifyConfirmation(holder.key().generatePublicKey().getEncoded(),
                    new Confirmation(row.get("owner_id").toString(), row.get("person_id").toString(),
                            row.get("activation_id").toString(), (String) row.get("issued_at"), items),
                    (byte[]) row.get("signature"))).isTrue();
        }
        return rows.size();
    }

    @Test
    void aScheduledCapsuleCannotBeReported() {
        ready(1, 30);
        armAndEscalate();
        confirmNow(trusted.get(0));
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        mini(recipient, "POST", reports(), body(List.of(b64(TestOwners.bytes(80)))), 403, "NOT_AVAILABLE");
    }

    // Helpers

    /** k = 2 of three trusted persons; the first two confirmed, and the capsule is AVAILABLE. */
    private void releasedByTwoOfThree(boolean twoRecipients) {
        ready(3, 0, twoRecipients);
        settings(2);
        commit(2, 2);
        armAndEscalate();
        confirmNow(trusted.get(0));
        confirmNow(trusted.get(1));
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(shares()).hasSize(2);
    }

    /** As above, with this many capsules. */
    private List<UUID> releasedCapsules(int count) {
        ready(3, 0);
        settings(2);
        commit(2, 2);
        List<UUID> capsules = new ArrayList<>(List.of(capsule));
        while (capsules.size() < count) {
            capsule = createCapsule(0);
            commit(1, 2);
            capsules.add(capsule);
        }
        armAndEscalate();
        confirmNow(trusted.get(0));
        confirmNow(trusted.get(1));
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        return capsules;
    }

    /** Every trusted person got this many messages, and the owner as many emails. */
    private void expectMessages(int count) {
        for (Holder holder : trusted) {
            assertThat(telegram.to(holder.telegramUserId())).hasSize(count);
        }
        assertThat(emails.to(email())).hasSize(count);
    }

    /** One run of the job for the owner's messages about confirmations. */
    private void noticesWaiting() {
        notices.sendWaiting();
        Settled.await(messages);
    }

    private List<String> subjects() {
        return emails.to(email()).stream().map(EmailMessage::subject).toList();
    }

    private String nameOf(Holder holder) {
        return jdbc.sql("select name from person where id = ?").param(holder.personId()).query(String.class).single();
    }

    private void withdraw(Holder holder) {
        mini(holder, "DELETE", "/api/v1/mini/confirmations/" + id() + "?activationId=" + jdbc
                .sql("select activation_id from activation_process where owner_id = ?").param(id()).query(UUID.class)
                .single(), null, 204, null);
    }

    /** The confirmation is answered; its messages may still be on their way. */
    private void confirmWithoutWaiting(Holder holder) throws Exception {
        JsonNode task = TestHttp.json(send(holder, "GET", "/api/v1/mini/confirmations/" + id(), null));
        String body = confirmation(holder, task, clock.now().toString(), holder.key(), true);
        assertThat(send(holder, "POST", "/api/v1/mini/confirmations/" + id(), body).statusCode()).isEqualTo(202);
    }

    private void confirmWhileTheQueueIsStopped(Holder holder) {
        messages.stop();
        try {
            confirmNow(holder);
        } finally {
            messages.start();
        }
    }

    /** The job queues a message, and the change commits while it waits for the owner lock; then it is undone. */
    private void overtaken(UUID person, Runnable change) {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("select id from owner where id = ? for update").param(id()).query(UUID.class).single();
            try (ExecutorService other = Executors.newSingleThreadExecutor()) {
                other.submit(() -> {
                    notices.sendWaiting();
                    BlockedSessions.await(jdbc, 1);
                    return null;
                }).get();
            } catch (InterruptedException | ExecutionException failed) {
                throw new IllegalStateException(failed);
            }
            change.run();
        });
        Settled.await(messages);
        jdbc.sql("update activation_process set state = 'AWAITING_CONFIRMATION', activation_id = (select max(activation_id::text)"
                + "::uuid from confirmation where owner_id = ? and person_id = ?) where owner_id = ?")
                .params(id(), person, id()).update();
    }

    /** One run of the job that sends what is still waiting. */
    private void sendWaiting() {
        invalidShares.sendWaiting();
        Settled.await(messages);
    }

    private void awaitSent(int count) throws InterruptedException {
        for (int i = 0; i < 300 && telegram.sent.size() < count; i++) {
            Thread.sleep(10);
        }
        assertThat(telegram.sent).hasSizeGreaterThanOrEqualTo(count);
    }

    /** No connection of the pool is in use, so no lock can be held either. */
    private void assertNothingIsHeld() throws InterruptedException {
        for (int i = 0; i < 100 && pool.getHikariPoolMXBean().getActiveConnections() > 0; i++) {
            Thread.sleep(10);
        }
        assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
    }

    private List<String> sharesOf(Holder holder) {
        List<String> shares = new ArrayList<>();
        mini(holder, "GET", "/api/v1/mini/capsules/" + capsule, null, 200, null).path("sealedShares")
                .forEach(share -> shares.add(share.asString()));
        return shares;
    }

    private String shareOf(Holder holder) {
        return b64(jdbc.sql("select sealed_share from confirmation_share where person_id = ? and recipient_id = ?")
                .params(holder.personId(), recipient.personId()).query(byte[].class).single());
    }

    private String report(List<String> shares) {
        return mini(recipient, "POST", reports(), body(shares), 200, null).path("outcome").asString();
    }

    private String reports() {
        return "/api/v1/mini/capsules/" + capsule + "/invalid-shares";
    }

    private static String body(List<String> shares) {
        return "{\"sealedShares\":[\"" + String.join("\",\"", shares) + "\"]}";
    }

    /** All three confirm; the second recipient loses the key before the third. What that recipient sees at the end. */
    private JsonNode releaseWithTwoSharesForTheSecondRecipient() {
        escalate();
        confirmNow(trusted.get(0));
        confirmNow(trusted.get(1));
        jdbc.sql("update contact set key_lost = true where id = (select contact_id from person where id = ?)")
                .param(secondRecipient.personId()).update();
        confirmNow(trusted.get(2));
        runTo(instant(owner.expect(200, "GET", "/api/v1/activation", null), "waitingPeriodEndsAt"));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString()).isEqualTo("RELEASED");
        return mini(secondRecipient, "GET", "/api/v1/mini/capsules", null, 200, null);
    }

    private void confirmNow(Holder holder) {
        confirm(holder, mini(holder, "GET", "/api/v1/mini/confirmations/" + id(), null, 200, null),
                clock.now().toString(), 202, null);
    }

    /** The shares that the recipient of the released capsule gets. */
    private List<String> shares() {
        return sharesOf(recipient);
    }

    private void expectConfirmations(int count, String state) {
        JsonNode activation = owner.expect(200, "GET", "/api/v1/activation", null);
        assertThat(activation.path("confirmations").asInt()).isEqualTo(count);
        assertThat(activation.path("state").asString()).isEqualTo(state);
    }

    /** The person's phone has a new key, which the owner has not compared yet. */
    private Holder replaceKey(Holder holder) {
        Ed25519PrivateKeyParameters key = new Ed25519PrivateKeyParameters(RANDOM);
        jdbc.sql("update contact set public_key = ? where telegram_user_id = ?")
                .params(key.generatePublicKey().getEncoded(), holder.telegramUserId()).update();
        return new Holder(holder.personId(), holder.telegramUserId(), key);
    }

    private void verify(Holder holder) {
        owner.expect(204, "POST", "/api/v1/persons/" + holder.personId() + "/verify-key",
                "{\"publicKey\":\"" + b64(holder.key().generatePublicKey().getEncoded()) + "\"}");
    }

    private void settings(int k) {
        owner.expect(200, "PUT", "/api/v1/activation/settings", "{\"checkInIntervalDays\":1,\"checkInTime\":\"10:00\","
                + "\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\"],\"k\":" + k
                + ",\"waitingPeriodDays\":7}");
    }

    /** k trusted persons and a recipient with real VERIFIED keys, one capsule with this release delay. */
    private void ready(int trustedPersons, int releaseDelayDays) {
        ready(trustedPersons, releaseDelayDays, false);
    }

    /** As above; with {@code twoRecipients} the capsule has a second recipient. */
    private void ready(int trustedPersons, int releaseDelayDays, boolean twoRecipients) {
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(id(), ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)).update();
        trusted = new ArrayList<>();
        for (int i = 0; i < trustedPersons; i++) {
            trusted.add(person("TRUSTED_PERSON"));
        }
        recipient = person("RECIPIENT");
        secondRecipient = twoRecipients ? person("RECIPIENT") : null;
        settings(trustedPersons);
        capsule = createCapsule(releaseDelayDays);
        commit(1);
    }

    private UUID createCapsule(int releaseDelayDays) {
        UUID created = UUID.randomUUID();
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + created + "\",\"encryptedTitle\":\""
                + b64(TestOwners.bytes(45)) + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61))
                + "\",\"releaseDelayDays\":" + releaseDelayDays + ",\"recipientIds\":[\"" + recipient.personId()
                + (secondRecipient == null ? "" : "\",\"" + secondRecipient.personId()) + "\"]}");
        return created;
    }

    /** Uploads the content of this key version and commits shares to every trusted person. */
    private void commit(int keyVersion) {
        commit(keyVersion, trusted.size());
    }

    private void commit(int keyVersion, int k) {
        String path = "/api/v1/capsules/" + capsule + "/content";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .headers(owner.owner().headers("Content-Type", "application/octet-stream", "X-DL-Key-Version",
                        Integer.toString(keyVersion)))
                .PUT(HttpRequest.BodyPublishers.ofString(CONTENT)).build();
        String uploadId;
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
            uploadId = TestHttp.json(response).path("uploadId").asString();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
        owner.expect(204, "PUT", "/api/v1/capsules/" + capsule + "/shares", shareSet(keyVersion, uploadId, k));
    }

    /** Shares of k for every trusted person; without {@code uploadId} a re-split of the current key. */
    private String shareSet(int keyVersion, @Nullable String uploadId, int k) {
        StringBuilder shares = new StringBuilder();
        for (Holder holder : trusted) {
            shares.append(shares.isEmpty() ? "" : ",").append("{\"trustedPersonId\":\"").append(holder.personId())
                    .append("\",\"sealedShare\":\"").append(b64(TestOwners.bytes(85))).append("\"}");
        }
        return "{\"keyVersion\":" + keyVersion + (uploadId == null ? "" : ",\"uploadId\":\"" + uploadId + "\"")
                + ",\"k\":" + k + ",\"n\":" + trusted.size() + ",\"scheme\":\""
                + (k == 1 ? "copy" : "shamir") + "\",\"encryptedTitle\":\"" + b64(TestOwners.bytes(45))
                + "\",\"ownerWrappedKey\":\"" + b64(TestOwners.bytes(61)) + "\",\"shares\":[" + shares + "]}";
    }

    private Holder person(String role) {
        UUID personId = UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", "{\"roles\":[\"" + role
                + "\"],\"name\":\"Айгерим\",\"phone\":\"+7703" + ThreadLocalRandom.current().nextInt(1_000_000,
                10_000_000) + "\"}").path("personId").asString());
        Ed25519PrivateKeyParameters key = new Ed25519PrivateKeyParameters(RANDOM);
        byte[] publicKey = key.generatePublicKey().getEncoded();
        long telegramUserId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        UUID contactId = UUID.randomUUID();
        jdbc.sql("insert into contact (id, telegram_user_id, public_key, language, created_at) values (?, ?, ?, 'ru', now())")
                .params(contactId, telegramUserId, publicKey).update();
        jdbc.sql("update person set contact_id = ?, invitation = 'ACCEPTED', invitation_token_hash = null where id = ?")
                .params(contactId, personId).update();
        owner.expect(204, "POST", "/api/v1/persons/" + personId + "/verify-key",
                "{\"publicKey\":\"" + b64(publicKey) + "\"}");
        return new Holder(personId, telegramUserId, key);
    }

    private void armAndEscalate() {
        owner.expect(200, "POST", "/api/v1/activation/arm", null);
        escalate();
    }

    /** From ACTIVE to AWAITING_CONFIRMATION without answers. */
    private void escalate() {
        Instant scheduled = clock.now().atZone(ALMATY).toLocalDate().plusDays(1).atTime(LocalTime.of(10, 0))
                .atZone(ALMATY).toInstant();
        moveTo(scheduled);
        moveTo(scheduled.plus(Duration.ofDays(2)));
        moveTo(scheduled.plus(Duration.ofDays(3)));
        moveTo(scheduled.plus(Duration.ofDays(3)).plus(Duration.ofHours(1)));
        assertThat(owner.expect(200, "GET", "/api/v1/activation", null).path("state").asString())
                .isEqualTo("AWAITING_CONFIRMATION");
    }

    /** Signs the task's pairs with re-sealed shares; the Base64 of the share sealed to the recipient. */
    private String confirm(Holder holder, JsonNode task, String issuedAt, int status, @Nullable String code) {
        String body = confirmation(holder, task, issuedAt, holder.key(), true);
        mini(holder, "POST", "/api/v1/mini/confirmations/" + id(), body, status, code);
        return JSON.readTree(body).path("items").get(0).path("sealedShare").asString();
    }

    private String confirmation(Holder holder, JsonNode task, String issuedAt, Ed25519PrivateKeyParameters key,
            boolean allItems) {
        List<Confirmation.Item> items = new ArrayList<>();
        StringBuilder json = new StringBuilder();
        for (JsonNode capsuleTask : task.path("capsules")) {
            for (JsonNode recipientTask : capsuleTask.path("recipients")) {
                byte[] sealed = TestOwners.bytes(80);
                items.add(new Confirmation.Item(capsuleTask.path("capsuleId").asString(),
                        capsuleTask.path("keyVersion").asInt(), recipientTask.path("recipientId").asString(), sealed));
            }
        }
        if (!allItems) {
            Confirmation.Item first = items.removeFirst();
            items.add(new Confirmation.Item(first.capsuleId(), first.keyVersion(), UUID.randomUUID().toString(),
                    first.sealedShare()));
        }
        for (Confirmation.Item item : items) {
            json.append(json.isEmpty() ? "" : ",").append("{\"capsuleId\":\"").append(item.capsuleId())
                    .append("\",\"keyVersion\":").append(item.keyVersion()).append(",\"recipientId\":\"")
                    .append(item.recipientId()).append("\",\"sealedShare\":\"").append(b64(item.sealedShare()))
                    .append("\"}");
        }
        String activationId = task.path("activationId").asString();
        byte[] message = new Confirmation(id().toString(), holder.personId().toString(), activationId, issuedAt,
                items).canonicalBytes();
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, key);
        signer.update(message, 0, message.length);
        return "{\"activationId\":\"" + activationId + "\",\"issuedAt\":\"" + issuedAt + "\",\"items\":[" + json
                + "],\"signature\":\"" + b64(signer.generateSignature()) + "\"}";
    }

    private String status(Holder holder) {
        JsonNode roles = mini(holder, "GET", "/api/v1/mini/me", null, 200, null).path("roles");
        for (JsonNode role : roles) {
            if (role.path("ownerId").asString().equals(id().toString())) {
                return role.path("status").asString();
            }
        }
        throw new AssertionError("no role with this owner");
    }

    private SendMessage lastTo(long telegramUserId) {
        List<SendMessage> to = telegram.sent.stream()
                .filter(message -> message.getChatId().equals(Long.toString(telegramUserId))).toList();
        assertThat(to).isNotEmpty();
        return to.getLast();
    }

    private long ownerTelegram() {
        return jdbc.sql("select telegram_user_id from owner_telegram where owner_id = ?").param(id())
                .query(Long.class).single();
    }

    /** Time passes while the server runs: every event on the way is processed at its own time. */
    private void runTo(Instant time) {
        dueEvents.processDue();
        for (Instant next = dueEvents.nextDueAt().orElse(Instant.MAX); !next.isAfter(time);
                next = dueEvents.nextDueAt().orElse(Instant.MAX)) {
            moveTo(next);
        }
        moveTo(time);
    }

    /** One jump, then one run of the job: with an event on the way, as if the server was down until then. */
    private void moveTo(Instant time) {
        if (time.isAfter(clock.now())) {
            clock.tick(Duration.between(clock.now(), time));
        }
        dueEvents.processDue();
        owner = new OwnerClient(port, TestOwners.login(jdbc, id(), clock.now()));
    }

    private HttpResponse<String> send(Holder holder, String method, String path, @Nullable String json) {
        return TestHttp.send(method, "http://127.0.0.1:" + port + path, json, InitDataAuthenticator.HEADER,
                TestInitData.of(holder.telegramUserId(), clock.now()));
    }

    private JsonNode mini(Holder holder, String method, String path, @Nullable String json, int status,
            @Nullable String code) {
        HttpResponse<String> response = send(holder, method, path, json);
        Settled.await(messages);
        String contractPath = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), contractPath, response);
        if (code != null) {
            return TestHttp.problem(response, status, code);
        }
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? JSON.createObjectNode() : TestHttp.json(response);
    }

    /** Tables with a column that names an owner, a person or a capsule (information_schema). */
    private List<String> ownerTables() {
        return jdbc.sql("""
                select distinct table_name from information_schema.columns
                 where table_schema = current_schema()
                   and (column_name in ('owner_id', 'person_id', 'recipient_id', 'capsule_id')
                        or (column_name = 'id' and table_name in ('owner', 'person', 'capsule')))
                 order by table_name""").query(String.class).list();
    }

    /** Rows of this table that belong to the owner, its persons or its capsules. */
    private int rowsOf(String table, UUID ownerId, List<UUID> persons, List<UUID> capsules) {
        List<String> columns = jdbc.sql("""
                select column_name from information_schema.columns
                 where table_schema = current_schema() and table_name = ?""").param(table).query(String.class).list();
        List<String> conditions = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        for (String column : columns) {
            // The key of owner, person and capsule is "id"; elsewhere the column says what it names.
            String names = "id".equals(column) ? table + "_id" : column;
            switch (names) {
                case "owner_id" -> {
                    conditions.add(column + " = ?");
                    params.add(ownerId);
                }
                case "person_id", "recipient_id" -> {
                    conditions.add(column + " = any(?)");
                    params.add(persons.toArray(UUID[]::new));
                }
                case "capsule_id" -> {
                    conditions.add(column + " = any(?)");
                    params.add(capsules.toArray(UUID[]::new));
                }
                default -> {
                }
            }
        }
        return jdbc.sql("select count(*) from " + table + " where " + String.join(" or ", conditions))
                .params(params).query(Integer.class).single();
    }

    private static Instant instant(JsonNode node, String field) {
        return OffsetDateTime.parse(node.path(field).asString()).toInstant();
    }

    private String email() {
        return "owner-" + id() + "@example.kz";
    }

    private UUID id() {
        return owner.owner().id();
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
