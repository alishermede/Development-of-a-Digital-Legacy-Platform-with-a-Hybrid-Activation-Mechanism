package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ProblemCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The owner's channels (contract, "The owner's channels"): the Telegram account bound with a single-use bot link, and
 * the SMS number verified with a code. Both bots' messages are recorded instead of sent.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class OwnerChannelsTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern CODE = Pattern.compile("([0-9]{6})");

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
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    OwnerClient owner;
    long telegramUser;
    String phone;

    @BeforeEach
    void anOwner() {
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        telegramUser = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        phone = "+7707" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        telegram.sent.clear();
        sms.sent.clear();
    }

    // Telegram

    @Test
    void aSingleUseLinkBindsTheOwnersTelegram() {
        JsonNode session = owner.expect(200, "GET", "/api/v1/auth/session", null);
        assertThat(session.path("telegramLinked").asBoolean()).isFalse();
        assertThat(session.has("phoneMasked")).isFalse();

        JsonNode link = owner.expect(201, "POST", "/api/v1/account/telegram-link", null);
        assertThat(link.path("botLink").asString()).matches("https://t\\.me/[A-Za-z0-9_]+\\?start=own_[A-Za-z0-9_-]{43}");
        assertThat(OffsetDateTime.parse(link.path("expiresAt").asString()).toInstant())
                .isEqualTo(clock.now().plus(Duration.ofMinutes(15)));
        String token = token(link);

        start(telegramUser, token);
        assertThat(onlyBotMessage()).startsWith("Готово: этот Telegram-аккаунт привязан");
        assertThat(owner.expect(200, "GET", "/api/v1/auth/session", null).path("telegramLinked").asBoolean())
                .isTrue();

        start(telegramUser, token);
        assertThat(onlyBotMessage()).as("single use").startsWith("Ссылка для привязки недействительна");

        owner.expect(204, "DELETE", "/api/v1/account/telegram-link", null);
        assertThat(owner.expect(200, "GET", "/api/v1/auth/session", null).path("telegramLinked").asBoolean())
                .isFalse();
        owner.expect(204, "DELETE", "/api/v1/account/telegram-link", null);
    }

    @Test
    void aLinkExpiresAfterFifteenMinutesAndANewOneReplacesIt() {
        String first = token(owner.expect(201, "POST", "/api/v1/account/telegram-link", null));
        clock.tick(Duration.ofMinutes(1));
        String second = token(owner.expect(201, "POST", "/api/v1/account/telegram-link", null));
        start(telegramUser, first);
        assertThat(onlyBotMessage()).startsWith("Ссылка для привязки недействительна");
        clock.tick(Duration.ofMinutes(15));
        start(telegramUser, second);
        assertThat(onlyBotMessage()).startsWith("Ссылка для привязки недействительна");
    }

    @Test
    void aTelegramAccountBelongsToOneOwner() {
        start(telegramUser, token(owner.expect(201, "POST", "/api/v1/account/telegram-link", null)));
        telegram.sent.clear();
        OwnerClient other = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        start(telegramUser, token(other.expect(201, "POST", "/api/v1/account/telegram-link", null)));
        assertThat(onlyBotMessage()).startsWith("Этот Telegram-аккаунт уже привязан к другому аккаунту");
        assertThat(other.expect(200, "GET", "/api/v1/auth/session", null).path("telegramLinked").asBoolean())
                .isFalse();
    }

    /** Start in the bot and a new link at once: both need the owner's row and the row of the link. */
    @Test
    void aNewLinkWhileTheBotUsesTheOldOneDoesNotDeadlock() throws Exception {
        String first = token(owner.expect(201, "POST", "/api/v1/account/telegram-link", null));
        clock.tick(Duration.ofMinutes(1));
        try (ExecutorService pool = Executors.newFixedThreadPool(2); Connection holder = dataSource.getConnection()) {
            // The new link waits for the owner lock first, then the bot starts; both run when the lock is released.
            holder.setAutoCommit(false);
            lockOwner(holder);
            Future<HttpResponse<String>> link =
                    pool.submit(() -> owner.send("POST", "/api/v1/account/telegram-link", null));
            BlockedSessions.await(jdbc, 1);
            Future<?> start = pool.submit(() -> start(telegramUser, first));
            BlockedSessions.await(jdbc, 2);
            holder.rollback();
            assertThat(link.get(30, TimeUnit.SECONDS).statusCode()).as(link.get().body()).isEqualTo(201);
            start.get(30, TimeUnit.SECONDS);
            // The new link came first, so the old one no longer binds, and the new one does.
            assertThat(onlyBotMessage()).startsWith("Ссылка для привязки недействительна");
            start(telegramUser, token(TestHttp.json(link.get())));
            assertThat(onlyBotMessage()).startsWith("Готово: этот Telegram-аккаунт привязан");
        }
    }

    @Test
    void aLinkOfAnAccountDeletedAtTheSameTimeIsInvalid() throws Exception {
        String token = token(owner.expect(201, "POST", "/api/v1/account/telegram-link", null));
        try (ExecutorService pool = Executors.newSingleThreadExecutor();
                Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            lockOwner(holder);
            Future<?> start = pool.submit(() -> start(telegramUser, token));
            BlockedSessions.await(jdbc, 1);
            try (PreparedStatement delete = holder.prepareStatement("delete from owner where id = ?")) {
                delete.setObject(1, owner.owner().id());
                delete.executeUpdate();
            }
            holder.commit();
            start.get(30, TimeUnit.SECONDS);
        }
        assertThat(onlyBotMessage()).startsWith("Ссылка для привязки недействительна");
    }

    private void lockOwner(Connection connection) throws SQLException {
        try (PreparedStatement lock = connection.prepareStatement("select id from owner where id = ? for update")) {
            lock.setObject(1, owner.owner().id());
            lock.executeQuery().close();
        }
    }

    // SMS number

    @Test
    void theCodeFromTheSmsVerifiesTheNumber() {
        subscribe(phone);
        JsonNode sent = owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"" + phone + "\"}");
        assertThat(sent.path("smsSent").asBoolean()).isTrue();
        assertThat(OffsetDateTime.parse(sent.path("expiresAt").asString()).toInstant())
                .isEqualTo(clock.now().plus(Duration.ofMinutes(10)));
        String code = codeFromSms();

        owner.problem(422, "WRONG_CODE", "POST", "/api/v1/account/phone/verify", code(wrong(code)));
        JsonNode session = owner.expect(200, "POST", "/api/v1/account/phone/verify", code(code));
        assertThat(session.path("phoneMasked").asString())
                .isEqualTo("+7 707 *** ** " + phone.substring(10));
        owner.problem(410, ProblemCodes.GONE, "POST", "/api/v1/account/phone/verify", code(code));

        owner.expect(204, "DELETE", "/api/v1/account/phone", null);
        assertThat(owner.expect(200, "GET", "/api/v1/auth/session", null).has("phoneMasked")).isFalse();
    }

    @Test
    void aCodeReplacedByANewerOneFailsAndTheNewerOneStillWorks() {
        subscribe(phone);
        owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"" + phone + "\"}");
        String older = codeFromSms();
        clock.tick(Duration.ofMinutes(1));
        owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"" + phone + "\"}");
        String newer = codeFromSms();
        if (!older.equals(newer)) {
            owner.problem(422, "WRONG_CODE", "POST", "/api/v1/account/phone/verify", code(older));
        }
        assertThat(owner.expect(200, "POST", "/api/v1/account/phone/verify", code(newer)).path("phoneMasked")
                .asString()).as("the newer code still works (review of #62)").endsWith(phone.substring(10));
    }

    @Test
    void aCodeHasFiveAttemptsAndTenMinutes() {
        subscribe(phone);
        owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"" + phone + "\"}");
        String code = codeFromSms();
        for (int attempt = 1; attempt <= 5; attempt++) {
            owner.problem(422, "WRONG_CODE", "POST", "/api/v1/account/phone/verify", code(wrong(code)));
        }
        owner.problem(410, ProblemCodes.GONE, "POST", "/api/v1/account/phone/verify", code(code));

        clock.tick(Duration.ofMinutes(1));
        owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"" + phone + "\"}");
        String fresh = codeFromSms();
        clock.tick(Duration.ofMinutes(10));
        owner.problem(410, ProblemCodes.GONE, "POST", "/api/v1/account/phone/verify", code(fresh));
        assertThat(owner.expect(200, "GET", "/api/v1/auth/session", null).has("phoneMasked")).isFalse();
    }

    @Test
    void codesAndLinksAreLimitedToOneAMinuteAndTenADayBecauseEachCostsAMessage() {
        String body = "{\"phone\":\"" + phone + "\"}";
        owner.expect(202, "PUT", "/api/v1/account/phone", body);
        owner.expect(201, "POST", "/api/v1/account/telegram-link", null);
        expectRefused("PUT", "/api/v1/account/phone", body, Duration.ofMinutes(1));
        expectRefused("POST", "/api/v1/account/telegram-link", null, Duration.ofMinutes(1));
        clock.tick(Duration.ofSeconds(30));
        expectRefused("PUT", "/api/v1/account/phone", body, Duration.ofSeconds(30));
        clock.tick(Duration.ofSeconds(30));
        // A mistyped number costs a minute, not a day: the next code goes out.
        for (int request = 2; request <= 10; request++) {
            owner.expect(202, "PUT", "/api/v1/account/phone", body);
            owner.expect(201, "POST", "/api/v1/account/telegram-link", null);
            clock.tick(Duration.ofMinutes(1));
        }
        // Ten in 24 hours: the first one, 10 minutes ago, leaves the window first.
        expectRefused("PUT", "/api/v1/account/phone", body, Duration.ofHours(24).minusMinutes(10));
        expectRefused("POST", "/api/v1/account/telegram-link", null, Duration.ofHours(24).minusMinutes(10));
        // Exactly 24 hours after the first one, it has left the window: one more of each goes out.
        clock.tick(Duration.ofHours(24).minusMinutes(10));
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
        owner.expect(202, "PUT", "/api/v1/account/phone", body);
        owner.expect(201, "POST", "/api/v1/account/telegram-link", null);
        // Both limits refuse now; the requests are a minute apart, so both waits are one minute.
        expectRefused("PUT", "/api/v1/account/phone", body, Duration.ofMinutes(1));
        owner.problem(422, ProblemCodes.INVALID, "PUT", "/api/v1/account/phone", "{\"phone\":\"87011234567\"}");
    }

    private void expectRefused(String method, String path, String body, Duration retryAfter) {
        HttpResponse<String> refused = owner.send(method, path, body);
        TestHttp.problem(refused, 429, ProblemCodes.RATE_LIMITED);
        assertThat(refused.headers().firstValue("Retry-After")).hasValue(Long.toString(retryAfter.toSeconds()));
    }

    @Test
    void aNumberThatNeverSubscribedGetsNoCode() {
        JsonNode sent = owner.expect(202, "PUT", "/api/v1/account/phone", "{\"phone\":\"" + phone + "\"}");
        assertThat(sent.path("smsSent").asBoolean()).isFalse();
        assertThat(sms.sent).isEmpty();
    }

    // Helpers

    private static String token(JsonNode link) {
        String value = link.path("botLink").asString();
        return value.substring(value.indexOf("start=own_") + "start=own_".length());
    }

    private void start(long user, String token) {
        bot.handle(update(user, "\"text\":\"/start own_" + token + "\""));
    }

    private void subscribe(String number) {
        emulator.handle(update(telegramUser, "\"contact\":{\"phone_number\":\"" + number
                + "\",\"first_name\":\"A\",\"user_id\":" + telegramUser + "}"));
        sms.sent.clear();
    }

    private String codeFromSms() {
        List<SendMessage> sent = List.copyOf(sms.sent);
        assertThat(sent).hasSize(1);
        sms.sent.clear();
        assertThat(sent.getFirst().getText()).startsWith("SMS\n\nMURA: код подтверждения номера ");
        Matcher matcher = CODE.matcher(sent.getFirst().getText());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    private static String code(String value) {
        return "{\"code\":\"" + value + "\"}";
    }

    private String onlyBotMessage() {
        List<SendMessage> sent = List.copyOf(telegram.sent);
        assertThat(sent).hasSize(1);
        telegram.sent.clear();
        return sent.getFirst().getText();
    }

    private Update update(long user, String content) {
        return JSON.readValue("""
                {"update_id":1,"message":{"message_id":1,"date":%d,"chat":{"id":%d,"type":"private"},
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"ru"},%s}}"""
                .formatted(clock.now().getEpochSecond(), user, user, content), Update.class);
    }
}
