package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestInitData;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.crypto.SafetyCodes;
import kz.dlp.shared.error.ProblemCodes;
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
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardRemove;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * The way of an invitation (contract, "Invitations"): the owner invites, the person starts the bot with the link,
 * shares their own contact, and accepts or declines in the Mini App. Bot updates go straight to {@link BotUpdates};
 * the bot's messages are recorded instead of sent. The Mini App requests carry initData signed with the test bot
 * token and are checked against the contract.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class InvitationsTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BotUpdates bot;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    @Autowired
    MessageQueue messages;

    OwnerClient owner;
    long person;
    String phone;

    @BeforeEach
    void newOwnerAndPerson() {
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        person = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        phone = "+7701" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        telegram.sent.clear();
    }

    // The bot

    @Test
    void startShowsTheWelcomeAndAsksForTheOwnContact() {
        String token = invite("TRUSTED_PERSON\",\"RECIPIENT");
        start(person, token);
        SendMessage welcome = only();
        assertThat(welcome.getChatId()).isEqualTo(Long.toString(person));
        assertThat(welcome.getText()).startsWith("Здравствуйте! Алексей приглашает вас в MURA")
                .contains("доверенное лицо", "получатель", "добровольное", "Если вы откажетесь, они будут удалены.",
                        "14 дней", "имя и номер будут удалены в течение следующих 24 часов").doesNotContain(phone);
        KeyboardButton share = ((ReplyKeyboardMarkup) welcome.getReplyMarkup()).getKeyboard().getFirst().getFirst();
        assertThat(share.getRequestContact()).isTrue();
        assertThat(share.getWebApp()).as("never a Mini App from a reply keyboard").isNull();
    }

    @Test
    void aKazakhTelegramGetsKazakhTexts() {
        bot.handle(update(person, "kk", "\"text\":\"/start inv_" + invite("RECIPIENT") + "\""));
        assertThat(only().getText()).startsWith("Сәлеметсіз бе! Алексей сізді").contains("алушы", "14 күн",
                "келесі 24 сағат ішінде жойылады");
    }

    @Test
    void anUnknownReplacedOrExpiredLinkIsRefused() {
        start(person, "A".repeat(43));
        assertThat(only().getText()).startsWith("Ссылка-приглашение недействительна");
        String first = invite("RECIPIENT");
        UUID personId = personId();
        owner.expect(201, "POST", "/api/v1/persons/" + personId + "/resend", null);
        telegram.sent.clear();
        start(person, first);
        assertThat(only().getText()).as("replaced by a resend").startsWith("Ссылка-приглашение недействительна");
        mini(person, "GET", "/api/v1/mini/invitations/" + first, null, 410, ProblemCodes.GONE);
    }

    @Test
    void aContactCountsOnlyIfItIsTheSendersOwnWithTheInvitedNumber() {
        String token = invite("TRUSTED_PERSON");
        start(person, token);
        telegram.sent.clear();
        contact(person, person + 1, phone);
        assertThat(only().getText()).as("a forwarded contact").startsWith("Отправьте свой номер");
        contact(person, null, phone);
        assertThat(only().getText()).as("a contact without user_id").startsWith("Отправьте свой номер");
        contact(person, person, "+77019999999".equals(phone) ? "+77018888888" : "+77019999999");
        assertThat(only().getText()).as("another number").startsWith("Этот номер не совпадает")
                .doesNotContain(phone);
        JsonNode details = mini(person, "GET", "/api/v1/mini/invitations/" + token, null, 200, null);
        assertThat(details.path("phoneVerified").asBoolean()).isFalse();
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(TestOwners.bytes(32)), 403,
                "PHONE_NOT_VERIFIED");
    }

    @Test
    void aContactWithoutAStartedLinkAsksToOpenTheLink() {
        invite("RECIPIENT");
        contact(person, person, phone);
        assertThat(only().getText()).startsWith("Сначала откройте ссылку");
    }

    @Test
    void theOwnContactBindsTheInvitationAndTheMiniAppAccepts() {
        String token = invite("TRUSTED_PERSON");
        start(person, token);
        telegram.sent.clear();
        contact(person, person, phone.substring(1));
        assertThat(telegram.sent).hasSize(2);
        assertThat(telegram.sent.get(0).getText()).isEqualTo("Номер подтверждён.");
        assertThat(telegram.sent.get(0).getReplyMarkup()).isInstanceOf(ReplyKeyboardRemove.class);
        InlineKeyboardMarkup open = (InlineKeyboardMarkup) telegram.sent.get(1).getReplyMarkup();
        assertThat(open.getKeyboard().getFirst().getFirst().getWebApp().getUrl())
                .isEqualTo("https://stand.example.kz/mini?invitation=" + token);

        JsonNode details = mini(person, "GET", "/api/v1/mini/invitations/" + token, null, 200, null);
        assertThat(details.path("ownerName").asString()).isEqualTo("Алексей");
        assertThat(details.path("roles").toString()).isEqualTo("[\"TRUSTED_PERSON\"]");
        assertThat(details.path("phoneVerified").asBoolean()).isTrue();
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("keyStatus").asString())
                .as("no key before acceptance").isEqualTo("NONE");

        byte[] key = TestOwners.bytes(32);
        JsonNode me = mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(key), 200, null);
        assertThat(me.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
        assertThat(me.path("language").asString()).as("from initData").isEqualTo("ru");
        assertThat(me.path("roles").get(0).path("ownerId").asString()).isEqualTo(owner.owner().id().toString());
        assertThat(me.path("roles").get(0).path("ownerName").asString()).isEqualTo("Алексей");
        assertThat(me.path("roles").get(0).path("status").asString()).isEqualTo("ACCEPTED");

        JsonNode listed = only(owner.expect(200, "GET", "/api/v1/persons", null));
        assertThat(listed.path("invitation").asString()).isEqualTo("ACCEPTED");
        assertThat(listed.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
        assertThat(listed.path("publicKey").asString()).isEqualTo(Base64.getEncoder().encodeToString(key));
        assertThat(listed.path("safetyCode").asString()).isEqualTo(SafetyCodes.of(key));

        owner.expect(204, "POST", "/api/v1/persons/" + listed.path("id").asString() + "/verify-key",
                "{\"publicKey\":\"" + Base64.getEncoder().encodeToString(key) + "\"}");
        assertThat(mini(person, "GET", "/api/v1/mini/me", null, 200, null).path("keyStatus").asString())
                .isEqualTo("VERIFIED");
        mini(person, "GET", "/api/v1/mini/invitations/" + token, null, 410, ProblemCodes.GONE);
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(key), 410, ProblemCodes.GONE);
    }

    @Test
    void aRecipientHasNoCapsulesBeforeAnyRelease() {
        String token = invite("RECIPIENT");
        bind(person, token);
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(TestOwners.bytes(32)), 200,
                null);
        assertThat(mini(person, "GET", "/api/v1/mini/capsules", null, 200, null)).isEmpty();
    }

    @Test
    void aBoundInvitationIsGoneForAnyOtherTelegramUser() {
        String token = invite("RECIPIENT");
        bind(person, token);
        long stranger = person + 1;
        mini(stranger, "GET", "/api/v1/mini/invitations/" + token, null, 410, ProblemCodes.GONE);
        mini(stranger, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(TestOwners.bytes(32)), 410,
                ProblemCodes.GONE);
        mini(stranger, "POST", "/api/v1/mini/invitations/" + token + "/decline", null, 410, ProblemCodes.GONE);
        telegram.sent.clear();
        start(stranger, token);
        assertThat(only().getText()).startsWith("Ссылка-приглашение недействительна");
    }

    @Test
    void aDeclineNeedsNoContactAndDeletesTheNameAndPhone() {
        String token = invite("RECIPIENT");
        UUID personId = personId();
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/decline", null, 204, null);
        JsonNode listed = only(owner.expect(200, "GET", "/api/v1/persons", null));
        assertThat(listed.path("invitation").asString()).isEqualTo("DECLINED");
        assertThat(listed.has("name")).isFalse();
        assertThat(listed.has("phoneMasked")).isFalse();
        assertThat(jdbc.sql("select phone from person where id = ?").param(personId).query(String.class).optional())
                .isEmpty();
        owner.problem(409, "INVITATION_CLOSED", "POST", "/api/v1/persons/" + personId + "/resend", null);
        mini(person, "GET", "/api/v1/mini/invitations/" + token, null, 410, ProblemCodes.GONE);
    }

    /** FR-NOT-05: the owner learns at once, by name in the email and in Telegram, without it in an SMS. */
    @Test
    void aDeclinedInvitationIsToldToTheOwnerOnEveryChannel() {
        String token = invite("RECIPIENT");
        String name = jdbc.sql("select name from person where id = ?").param(personId()).query(String.class).single();
        OwnerChannels.link(jdbc, owner.owner().id());
        long sentTo = OwnerChannels.phone(jdbc, owner.owner().id());
        emails.sent.clear();
        telegram.sent.clear();
        sms.sent.clear();
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/decline", null, 204, null);
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/decline", null, 410, ProblemCodes.GONE);
        Settled.await(messages);
        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.getFirst().subject()).isEqualTo("MURA: приглашение отклонено");
        assertThat(emails.sent.getFirst().text()).contains("«" + name + "»: приглашение отклонено",
                "https://stand.example.kz/");
        assertThat(telegram.to(OwnerChannels.telegramOf(jdbc, owner.owner().id()))).hasSize(1);
        assertThat(OwnerChannels.texts(sms, sentTo)).hasSize(1);
        assertThat(OwnerChannels.texts(sms, sentTo).getFirst()).contains("отказался от участия")
                .doesNotContain(name);
    }

    @Test
    void anInvitationIsGoneAfterFourteenDays() {
        String token = invite("RECIPIENT");
        bind(person, token);
        clock.tick(Duration.ofDays(14));
        mini(person, "GET", "/api/v1/mini/invitations/" + token, null, 410, ProblemCodes.GONE);
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(TestOwners.bytes(32)), 410,
                ProblemCodes.GONE);
    }

    @Test
    void oneTelegramUserHasOneKeyForEveryOwner() {
        String first = invite("TRUSTED_PERSON");
        bind(person, first);
        byte[] key = TestOwners.bytes(32);
        mini(person, "POST", "/api/v1/mini/invitations/" + first + "/accept", accept(key), 200, null);

        OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        String token = token(second.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}"));
        bind(person, token);
        assertThat(only(second.expect(200, "GET", "/api/v1/persons", null)).has("publicKey"))
                .as("the key for the first owner is not shown to the second before acceptance").isFalse();
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(TestOwners.bytes(32)), 409,
                "KEY_MISMATCH");
        JsonNode me = mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(key), 200, null);
        List<String> owners = new ArrayList<>();
        me.path("roles").forEach(role -> owners.add(role.path("ownerName").asString()));
        assertThat(owners).containsExactlyInAnyOrder("Алексей", "Дана");
        assertThat(me.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
    }

    @Test
    void twoOwnersAcceptedAtOnceWithTwoKeysRegisterOneAndRefuseTheOther() throws Exception {
        for (int round = 0; round < 5; round++) {
            person = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
            phone = "+7704" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
            String first = invite("TRUSTED_PERSON");
            bind(person, first);
            OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
            String other = token(second.expect(201, "POST", "/api/v1/persons",
                    "{\"roles\":[\"RECIPIENT\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}"));
            bind(person, other);
            byte[] keyA = TestOwners.bytes(32);
            byte[] keyB = TestOwners.bytes(32);
            CountDownLatch start = new CountDownLatch(1);
            long user = person;
            Callable<Integer> acceptA = () -> {
                start.await();
                return TestHttp.send("POST", "http://127.0.0.1:" + port + "/api/v1/mini/invitations/" + first
                        + "/accept", accept(keyA), InitDataAuthenticator.HEADER, TestInitData.of(user, clock.now()))
                        .statusCode();
            };
            Callable<Integer> acceptB = () -> {
                start.await();
                return TestHttp.send("POST", "http://127.0.0.1:" + port + "/api/v1/mini/invitations/" + other
                        + "/accept", accept(keyB), InitDataAuthenticator.HEADER, TestInitData.of(user, clock.now()))
                        .statusCode();
            };
            List<Integer> statuses = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Integer> a = pool.submit(acceptA);
                Future<Integer> b = pool.submit(acceptB);
                start.countDown();
                statuses.add(a.get());
                statuses.add(b.get());
            }
            assertThat(statuses).as("round " + round).containsExactlyInAnyOrder(200, 409);
            byte[] registered = jdbc.sql("select public_key from contact where telegram_user_id = ?").param(person)
                    .query(byte[].class).single();
            assertThat(registered).isEqualTo(statuses.get(0) == 200 ? keyA : keyB);
            assertThat(jdbc.sql("select count(*) from person p join contact c on c.id = p.contact_id "
                    + "where c.telegram_user_id = ? and p.invitation = 'ACCEPTED'").param(person)
                    .query(Integer.class).single()).as("only the winning invitation is accepted").isEqualTo(1);
        }
    }

    @Test
    void aKeyReportedLostIsNotAcceptedAgain() {
        String first = invite("TRUSTED_PERSON");
        bind(person, first);
        byte[] key = TestOwners.bytes(32);
        mini(person, "POST", "/api/v1/mini/invitations/" + first + "/accept", accept(key), 200, null);
        jdbc.sql("update contact set key_lost = true where telegram_user_id = ?").param(person).update();
        JsonNode me = mini(person, "GET", "/api/v1/mini/me", null, 200, null);
        assertThat(me.path("keyStatus").asString()).isEqualTo("LOST");
        assertThat(me.has("publicKey")).isFalse();
        OwnerClient second = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        String token = token(second.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}"));
        bind(person, token);
        mini(person, "POST", "/api/v1/mini/invitations/" + token + "/accept", accept(key), 409, "KEY_MISMATCH");
    }

    @Test
    void theMiniAppNeedsFreshInitDataSignedForThisBot() {
        String url = "http://127.0.0.1:" + port + "/api/v1/mini/me";
        TestHttp.problem(TestHttp.send("GET", url, null), 401, ProblemCodes.UNAUTHENTICATED);
        String old = TestInitData.of(person, clock.now().minus(Duration.ofHours(2)));
        TestHttp.problem(TestHttp.send("GET", url, null, InitDataAuthenticator.HEADER, old), 401,
                ProblemCodes.UNAUTHENTICATED);
        String forged = TestInitData.signed(new LinkedHashMap<>(Map.of(
                "auth_date", Long.toString(clock.now().getEpochSecond()), "user", "{\"id\":" + person + "}")),
                "654321:another-bot");
        TestHttp.problem(TestHttp.send("GET", url, null, InitDataAuthenticator.HEADER, forged), 401,
                ProblemCodes.UNAUTHENTICATED);
        // An owner's session cookie does not open the Mini App, and does not turn a POST into a CSRF refusal.
        TestHttp.problem(TestHttp.send("GET", url, null, owner.owner().headers()), 401, ProblemCodes.UNAUTHENTICATED);
        TestHttp.problem(TestHttp.send("POST", url.replace("/me", "/invitations/" + "A".repeat(43) + "/decline"),
                null, "Cookie", "DL_SESSION=" + owner.owner().session()), 401, ProblemCodes.UNAUTHENTICATED);
        JsonNode me = mini(person, "GET", "/api/v1/mini/me", null, 200, null);
        assertThat(me.path("keyStatus").asString()).isEqualTo("NONE");
        assertThat(me.path("roles")).isEmpty();
    }

    @Test
    void theOwnerNeedsANameToInvite() {
        OwnerClient unnamed = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), null));
        String body = "{\"roles\":[\"RECIPIENT\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}";
        unnamed.problem(409, "NAME_REQUIRED", "POST", "/api/v1/persons", body);
        assertThat(unnamed.expect(200, "GET", "/api/v1/auth/session", null).has("name")).isFalse();
        for (String invalid : List.of("Alexei 2", "www.example.kz/x", " Alexei", "Alexei ", "-Alexei", "A".repeat(61),
                "Ann:", "")) {
            unnamed.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/account",
                    "{\"name\":\"" + invalid + "\"}");
        }
        // Control characters (Cc) and bidirectional controls, between letters too: the name goes into messages.
        for (String invalid : List.of("Ann\\na", "Ann\\ta", "Ann\\u0085a", "Ann\\u007fa", "Ann\\u202Ea",
                "Ann\\u202Aa", "Ann\\u2066a", "Ann\\u2069a")) {
            JsonNode problem = unnamed.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/account",
                    "{\"name\":\"" + invalid + "\"}");
            assertThat(problem.path("detail").asString()).isEqualTo("Invalid value: name.");
        }
        for (String valid : List.of("A", "Алексей Иванов", "Әлия Нұрланқызы", "O'Neil", "Anna-Maria", "Ж.")) {
            assertThat(unnamed.expect(200, "PATCH", "/api/v1/account", "{\"name\":\"" + valid + "\"}")
                    .path("name").asString()).isEqualTo(valid);
        }
        assertThat(unnamed.expect(200, "GET", "/api/v1/auth/session", null).path("name").asString()).isEqualTo("Ж.");
        unnamed.expect(201, "POST", "/api/v1/persons", body);
    }

    // Helpers

    private String invite(String roles) {
        return token(owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"" + roles + "\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}"));
    }

    private static String token(JsonNode invitation) {
        String link = invitation.path("botLink").asString();
        return link.substring(link.indexOf("start=inv_") + "start=inv_".length());
    }

    private UUID personId() {
        return UUID.fromString(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("id").asString());
    }

    /** Start, then share the own contact: the invitation is bound to this Telegram user. */
    private void bind(long telegramUserId, String token) {
        start(telegramUserId, token);
        contact(telegramUserId, telegramUserId, phone);
        assertThat(telegram.sent).anySatisfy(message -> assertThat(message.getText()).isEqualTo("Номер подтверждён."));
        telegram.sent.clear();
    }

    private void start(long telegramUserId, String token) {
        bot.handle(update(telegramUserId, "ru", "\"text\":\"/start inv_" + token + "\""));
    }

    private void contact(long telegramUserId, @Nullable Long contactUserId, String number) {
        bot.handle(update(telegramUserId, "ru", "\"contact\":{\"phone_number\":\"" + number
                + "\",\"first_name\":\"A\"" + (contactUserId == null ? "" : ",\"user_id\":" + contactUserId) + "}"));
    }

    private Update update(long telegramUserId, String language, String content) {
        return JSON.readValue("""
                {"update_id":1,"message":{"message_id":1,"date":%d,"chat":{"id":%d,"type":"private"},
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"%s"},%s}}"""
                .formatted(clock.now().getEpochSecond(), telegramUserId, telegramUserId, language, content),
                Update.class);
    }

    private SendMessage only() {
        assertThat(telegram.sent).hasSize(1);
        SendMessage message = telegram.sent.getFirst();
        telegram.sent.clear();
        return message;
    }

    private static String accept(byte[] key) {
        return "{\"consent\":true,\"publicKey\":\"" + Base64.getEncoder().encodeToString(key) + "\"}";
    }

    /** A Mini App request of this Telegram user, checked against the contract. */
    private JsonNode mini(long telegramUserId, String method, String path, @Nullable String json, int status,
            @Nullable String code) {
        HttpResponse<String> response = TestHttp.send(method, "http://127.0.0.1:" + port + path, json,
                InitDataAuthenticator.HEADER, TestInitData.of(telegramUserId, clock.now()));
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), path, response);
        if (code != null) {
            return TestHttp.problem(response, status, code);
        }
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? MissingNode.getInstance() : TestHttp.json(response);
    }

    private static JsonNode only(JsonNode list) {
        assertThat(list).hasSize(1);
        return list.get(0);
    }
}
