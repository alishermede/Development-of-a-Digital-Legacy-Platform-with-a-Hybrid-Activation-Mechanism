package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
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
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ProblemCodes;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * The person's key (contract, "The person's key"): key checks, a lost key and its replacement, and giving up a role.
 * Persons join through the bot and the Mini App as in {@link InvitationsTests}; emails to owners are recorded, and
 * every Mini App answer is checked against the contract.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class PersonKeyTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();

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

    OwnerClient alexei;
    OwnerClient dana;
    long person;
    String phone;
    Ed25519PrivateKeyParameters key;

    @BeforeEach
    void ownersAndAPerson() {
        alexei = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        dana = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Дана"));
        person = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        phone = "+7702" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        key = new Ed25519PrivateKeyParameters(RANDOM);
        telegram.sent.clear();
        emails.sent.clear();
    }

    // Key checks (FR-CRY-10)

    @Test
    void aKeyCheckProvesTheKeyAndUsesUpTheChallenge() {
        join(alexei, "TRUSTED_PERSON", publicKey(key));
        JsonNode issued = mini("GET", "/api/v1/mini/key-check", null, 200, null);
        byte[] challenge = Base64.getDecoder().decode(issued.path("challenge").asString());
        assertThat(challenge).hasSize(32);
        assertThat(OffsetDateTime.parse(issued.path("expiresAt").asString()).toInstant())
                .isEqualTo(clock.now().plus(Duration.ofMinutes(5)));

        mini("POST", "/api/v1/mini/key-check", answer(challenge, sign(key, challenge)), 204, null);
        assertThat(jdbc.sql("select key_checked_at from contact where telegram_user_id = ?").param(person)
                .query(OffsetDateTime.class).single().toInstant()).isEqualTo(clock.now());
        mini("POST", "/api/v1/mini/key-check", answer(challenge, sign(key, challenge)), 410, ProblemCodes.GONE);

        byte[] replaced = challenge();
        byte[] current = challenge();
        mini("POST", "/api/v1/mini/key-check", answer(replaced, sign(key, replaced)), 410, ProblemCodes.GONE);
        mini("POST", "/api/v1/mini/key-check", answer(current, sign(key, current)), 410, ProblemCodes.GONE);

        byte[] late = challenge();
        clock.tick(Duration.ofMinutes(5));
        mini("POST", "/api/v1/mini/key-check", answer(late, sign(key, late)), 410, ProblemCodes.GONE);
        assertThat(emails.sent).as("a used or expired challenge is no failed check").isEmpty();
    }

    @Test
    void aFailedKeyCheckNotifiesEveryOwnerOnceADay() {
        join(alexei, "TRUSTED_PERSON", publicKey(key));
        join(dana, "RECIPIENT", publicKey(key));
        Ed25519PrivateKeyParameters other = new Ed25519PrivateKeyParameters(RANDOM);
        byte[] challenge = challenge();
        mini("POST", "/api/v1/mini/key-check", answer(challenge, sign(other, challenge)), 422, "KEY_CHECK_FAILED");
        Settled.await(messages);
        EmailMessage notice = only(emails.to(email(alexei)));
        assertThat(notice.subject()).isEqualTo("MURA: ключ не прошёл проверку");
        assertThat(notice.text()).contains("«Айгерим»", "https://stand.example.kz/").doesNotContain(phone);
        assertThat(emails.to(email(dana))).hasSize(1);

        byte[] again = challenge();
        mini("POST", "/api/v1/mini/key-check", answer(again, new byte[64]), 422, "KEY_CHECK_FAILED");
        assertThat(emails.sent).as("at most once in 24 hours").hasSize(2);

        clock.tick(Duration.ofHours(24));
        byte[] nextDay = challenge();
        mini("POST", "/api/v1/mini/key-check", answer(nextDay, sign(other, nextDay)), 422, "KEY_CHECK_FAILED");
        assertThat(emails.sent).hasSize(4);
    }

    /** FR-NOT-05: every channel of the owner; an SMS names nobody and leaves room for a longer address. */
    @Test
    void aFailedKeyCheckAndARoleGivenUpAlsoGoByTelegramAndSms() {
        join(alexei, "TRUSTED_PERSON", publicKey(key));
        join(dana, "RECIPIENT", publicKey(key));
        OwnerChannels.link(jdbc, alexei.owner().id());
        long sentTo = OwnerChannels.phone(jdbc, alexei.owner().id());
        OwnerChannels.phone(jdbc, dana.owner().id());
        jdbc.sql("update owner set language = 'kk' where id = ?").param(dana.owner().id()).update();
        sms.sent.clear();
        telegram.sent.clear();
        byte[] challenge = challenge();
        mini("POST", "/api/v1/mini/key-check", answer(challenge, new byte[64]), 422, "KEY_CHECK_FAILED");
        Settled.await(messages);
        assertThat(OwnerChannels.texts(sms, sentTo)).hasSize(1);
        assertThat(OwnerChannels.texts(sms, sentTo).getFirst()).contains(
                "MURA: ключ одного из ваших людей не прошёл проверку. Откройте кабинет: https://stand.example.kz/");
        assertThat(telegram.to(OwnerChannels.telegramOf(jdbc, alexei.owner().id()))).hasSize(1);
        assertThat(sms.sent).hasSize(2);

        mini("POST", "/api/v1/mini/owners/" + alexei.owner().id() + "/decline-role", null, 204, null);
        mini("POST", "/api/v1/mini/owners/" + dana.owner().id() + "/decline-role", null, 204, null);
        Settled.await(messages);
        assertThat(OwnerChannels.texts(sms, sentTo).getLast()).contains(
                "MURA: человек из вашего списка отказался от участия. Откройте кабинет: https://stand.example.kz/");
        assertThat(sms.sent).hasSize(4).allSatisfy(message -> assertThat(message.getText())
                .doesNotContain("Айгерим", phone));
    }

    /** Only the events of FR-NOT-05 go by SMS, and only to a verified number. */
    @Test
    void aNewKeySendsNoSmsAndAnUnverifiedNumberGetsNone() {
        join(alexei, "TRUSTED_PERSON", publicKey(key));
        join(dana, "RECIPIENT", publicKey(key));
        OwnerChannels.phone(jdbc, alexei.owner().id());
        jdbc.sql("insert into owner_phone_code (owner_id, phone, code_hash, expires_at) values (?, ?, ?, now())")
                .params(dana.owner().id(), "+77081234567", new byte[32]).update();
        sms.sent.clear();
        mini("POST", "/api/v1/mini/key/lost", null, 204, null);
        Settled.await(messages);
        assertThat(emails.to(email(alexei))).hasSize(1);
        mini("POST", "/api/v1/mini/owners/" + dana.owner().id() + "/decline-role", null, 204, null);
        Settled.await(messages);
        assertThat(emails.to(email(dana))).hasSize(2);
        assertThat(sms.sent).isEmpty();
    }

    @Test
    void withoutAKeyThereIsNothingToCheckOrLose() {
        mini("GET", "/api/v1/mini/key-check", null, 409, "NO_KEY");
        mini("POST", "/api/v1/mini/key-check", answer(new byte[32], new byte[64]), 409, "NO_KEY");
        mini("POST", "/api/v1/mini/key/lost", null, 409, "NO_KEY");
        mini("PUT", "/api/v1/mini/key", newKey(publicKey(key)), 409, "KEY_NOT_LOST");
        mini("POST", "/api/v1/mini/owners/" + alexei.owner().id() + "/decline-role", null, 404,
                ProblemCodes.NOT_FOUND);

        join(alexei, "TRUSTED_PERSON", publicKey(key));
        mini("PUT", "/api/v1/mini/key", newKey(publicKey(key)), 409, "KEY_NOT_LOST");
        for (String path : List.of("/api/v1/mini/key-check", "/api/v1/mini/key/lost", "/api/v1/mini/key",
                "/api/v1/mini/owners/" + alexei.owner().id() + "/decline-role")) {
            String method = path.endsWith("/key") ? "PUT" : path.endsWith("check") ? "GET" : "POST";
            HttpResponse<String> response = TestHttp.send(method, "http://127.0.0.1:" + port + path,
                    method.equals("PUT") ? newKey(publicKey(key)) : null);
            TestHttp.problem(response, 401, ProblemCodes.UNAUTHENTICATED);
        }
        assertThat(emails.sent).isEmpty();
    }

    // A lost key (FR-CRY-17)

    @Test
    void aLostKeyIsLostForEveryOwnerAndNeverComesBack() {
        byte[] lost = publicKey(key);
        join(alexei, "TRUSTED_PERSON", lost);
        join(dana, "RECIPIENT", lost);
        alexei.expect(204, "POST", "/api/v1/persons/" + personOf(alexei).path("id").asString() + "/verify-key",
                "{\"publicKey\":\"" + base64(lost) + "\"}");
        byte[] pending = challenge();

        mini("POST", "/api/v1/mini/key/lost", null, 204, null);
        assertThat(personOf(alexei).path("keyStatus").asString()).isEqualTo("LOST");
        assertThat(personOf(dana).path("keyStatus").asString()).isEqualTo("LOST");
        JsonNode me = mini("GET", "/api/v1/mini/me", null, 200, null);
        assertThat(me.path("keyStatus").asString()).isEqualTo("LOST");
        assertThat(me.has("publicKey")).isFalse();
        EmailMessage notice = only(emails.to(email(alexei)));
        assertThat(notice.subject()).isEqualTo("MURA: ключ потерян");
        assertThat(notice.text()).contains("«Айгерим»");
        assertThat(emails.to(email(dana))).hasSize(1);
        mini("POST", "/api/v1/mini/key-check", answer(pending, sign(key, pending)), 409, "NO_KEY");
        mini("GET", "/api/v1/mini/key-check", null, 409, "NO_KEY");

        mini("POST", "/api/v1/mini/key/lost", null, 204, null);
        assertThat(emails.sent).as("a second report notifies nobody").hasSize(2);
        mini("PUT", "/api/v1/mini/key", newKey(lost), 422, ProblemCodes.INVALID);
        mini("PUT", "/api/v1/mini/key", "{\"publicKey\":\"" + base64(new byte[31]) + "\"}", 422,
                ProblemCodes.INVALID);

        Ed25519PrivateKeyParameters replacement = new Ed25519PrivateKeyParameters(RANDOM);
        me = mini("PUT", "/api/v1/mini/key", newKey(publicKey(replacement)), 200, null);
        assertThat(me.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
        assertThat(me.path("publicKey").asString()).isEqualTo(base64(publicKey(replacement)));
        assertThat(personOf(alexei).path("keyStatus").asString()).as("verified was the old key")
                .isEqualTo("UNVERIFIED");
        assertThat(personOf(alexei).path("publicKey").asString()).isEqualTo(base64(publicKey(replacement)));
        assertThat(emails.to(email(alexei))).last().satisfies(message ->
                assertThat(message.subject()).isEqualTo("MURA: новый ключ, сверьте код"));
        assertThat(emails.sent).hasSize(4);
        mini("PUT", "/api/v1/mini/key", newKey(publicKey(new Ed25519PrivateKeyParameters(RANDOM))), 409,
                "KEY_NOT_LOST");

        byte[] challenge = challenge();
        mini("POST", "/api/v1/mini/key-check", answer(challenge, sign(replacement, challenge)), 204, null);
        mini("POST", "/api/v1/mini/key/lost", null, 204, null);
        mini("PUT", "/api/v1/mini/key", newKey(publicKey(replacement)), 422, ProblemCodes.INVALID);
        mini("PUT", "/api/v1/mini/key", newKey(lost), 422, ProblemCodes.INVALID);
    }

    @Test
    void lossReportsAndNewKeysAreLimitedBecauseEachNotifiesTheOwners() {
        join(alexei, "TRUSTED_PERSON", publicKey(key));
        mini("POST", "/api/v1/mini/key/lost", null, 204, null);
        for (int change = 2; change <= 5; change++) {
            if (change % 2 == 0) {
                mini("PUT", "/api/v1/mini/key", newKey(publicKey(new Ed25519PrivateKeyParameters(RANDOM))), 200,
                        null);
            } else {
                mini("POST", "/api/v1/mini/key/lost", null, 204, null);
            }
            clock.tick(Duration.ofHours(1));
        }
        HttpResponse<String> limited = send("PUT", "/api/v1/mini/key",
                newKey(publicKey(new Ed25519PrivateKeyParameters(RANDOM))));
        TestHttp.problem(limited, 429, ProblemCodes.RATE_LIMITED);
        assertThat(limited.headers().firstValue("Retry-After")).hasValue(Long.toString(Duration.ofHours(20).toSeconds()));
        assertThat(emails.sent).hasSize(5);

        clock.tick(Duration.ofHours(20));
        mini("PUT", "/api/v1/mini/key", newKey(publicKey(new Ed25519PrivateKeyParameters(RANDOM))), 200, null);
    }

    @Test
    void twoLossReportsAtOnceNotifyOnce() throws Exception {
        join(alexei, "TRUSTED_PERSON", publicKey(key));
        join(dana, "TRUSTED_PERSON", publicKey(key));
        Callable<Integer> report = () -> send("POST", "/api/v1/mini/key/lost", null).statusCode();
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<Integer>> answers = pool.invokeAll(List.of(report, report, report, report));
            for (Future<Integer> answer : answers) {
                assertThat(answer.get()).isEqualTo(204);
            }
        }
        Settled.await(messages);
        assertThat(emails.sent).hasSize(2);
        assertThat(jdbc.sql("select count(*) from key_change kc join contact c on c.id = kc.contact_id "
                + "where c.telegram_user_id = ?").param(person).query(Integer.class).single()).isEqualTo(1);
    }

    // Giving up a role (FR-TRU-06)

    @Test
    void decliningARoleEndsItWithOneOwnerOnly() {
        join(alexei, "TRUSTED_PERSON\",\"RECIPIENT", publicKey(key));
        join(dana, "RECIPIENT", publicKey(key));
        String personId = personOf(alexei).path("id").asString();

        mini("POST", "/api/v1/mini/owners/" + alexei.owner().id() + "/decline-role", null, 204, null);
        JsonNode listed = personOf(alexei);
        assertThat(listed.path("invitation").asString()).isEqualTo("DECLINED");
        assertThat(listed.has("name")).isFalse();
        assertThat(listed.has("phoneMasked")).isFalse();
        assertThat(jdbc.sql("select phone from person where id = ?").param(UUID.fromString(personId))
                .query(String.class).optional()).isEmpty();
        EmailMessage notice = only(emails.to(email(alexei)));
        assertThat(notice.subject()).isEqualTo("MURA: отказ от участия");
        assertThat(notice.text()).contains("«Айгерим»").doesNotContain(phone);
        assertThat(emails.to(email(dana))).isEmpty();

        JsonNode me = mini("GET", "/api/v1/mini/me", null, 200, null);
        assertThat(me.path("roles")).hasSize(1);
        assertThat(me.path("roles").get(0).path("ownerId").asString()).isEqualTo(dana.owner().id().toString());
        assertThat(personOf(dana).path("invitation").asString()).isEqualTo("ACCEPTED");
        mini("POST", "/api/v1/mini/owners/" + alexei.owner().id() + "/decline-role", null, 404,
                ProblemCodes.NOT_FOUND);
        mini("POST", "/api/v1/mini/owners/" + UUID.randomUUID() + "/decline-role", null, 404, ProblemCodes.NOT_FOUND);
        assertThat(emails.sent).hasSize(1);
    }

    @Test
    void anOwnerReadsNoticesInTheirLanguage() {
        jdbc.sql("update owner set language = 'kk' where id = ?").param(dana.owner().id()).update();
        join(dana, "RECIPIENT", publicKey(key));
        mini("POST", "/api/v1/mini/owners/" + dana.owner().id() + "/decline-role", null, 204, null);
        Settled.await(messages);
        EmailMessage notice = only(emails.to(email(dana)));
        assertThat(notice.subject()).isEqualTo("MURA: қатысудан бас тарту");
        assertThat(notice.text()).startsWith("Сәлеметсіз бе!").contains("«Айгерим»");
    }

    // Helpers

    /** The owner invites the person, who starts the bot, shares the own contact and accepts with this key. */
    private void join(OwnerClient owner, String roles, byte[] publicKey) {
        JsonNode invitation = owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"" + roles + "\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}");
        String link = invitation.path("botLink").asString();
        String token = link.substring(link.indexOf("start=inv_") + "start=inv_".length());
        bot.handle(update("\"text\":\"/start inv_" + token + "\""));
        bot.handle(update("\"contact\":{\"phone_number\":\"" + phone + "\",\"first_name\":\"A\",\"user_id\":"
                + person + "}"));
        telegram.sent.clear();
        mini("POST", "/api/v1/mini/invitations/" + token + "/accept",
                "{\"consent\":true,\"publicKey\":\"" + base64(publicKey) + "\"}", 200, null);
    }

    private org.telegram.telegrambots.meta.api.objects.Update update(String content) {
        return JSON.readValue("""
                {"update_id":1,"message":{"message_id":1,"date":1,"chat":{"id":%d,"type":"private"},
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"ru"},%s}}"""
                .formatted(person, person, content),
                org.telegram.telegrambots.meta.api.objects.Update.class);
    }

    private JsonNode personOf(OwnerClient owner) {
        JsonNode list = owner.expect(200, "GET", "/api/v1/persons", null);
        assertThat(list).hasSize(1);
        return list.get(0);
    }

    private byte[] challenge() {
        return Base64.getDecoder().decode(mini("GET", "/api/v1/mini/key-check", null, 200, null)
                .path("challenge").asString());
    }

    private static byte[] sign(Ed25519PrivateKeyParameters privateKey, byte[] challenge) {
        byte[] domain = "dl/v1/key-check".getBytes(StandardCharsets.UTF_8);
        byte[] message = new byte[domain.length + 1 + challenge.length];
        System.arraycopy(domain, 0, message, 0, domain.length);
        System.arraycopy(challenge, 0, message, domain.length + 1, challenge.length);
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, privateKey);
        signer.update(message, 0, message.length);
        return signer.generateSignature();
    }

    private static byte[] publicKey(Ed25519PrivateKeyParameters privateKey) {
        return privateKey.generatePublicKey().getEncoded();
    }

    private static String answer(byte[] challenge, byte[] signature) {
        return "{\"challenge\":\"" + base64(challenge) + "\",\"signature\":\"" + base64(signature) + "\"}";
    }

    private static String newKey(byte[] publicKey) {
        return "{\"publicKey\":\"" + base64(publicKey) + "\"}";
    }

    private static String base64(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }

    private static String email(OwnerClient owner) {
        return "owner-" + owner.owner().id() + "@example.kz";
    }

    private static <T> T only(List<T> list) {
        assertThat(list).hasSize(1);
        return list.getFirst();
    }

    private HttpResponse<String> send(String method, String path, @Nullable String json) {
        return TestHttp.send(method, "http://127.0.0.1:" + port + path, json, InitDataAuthenticator.HEADER,
                TestInitData.of(person, clock.now()));
    }

    /** A Mini App request of the person, checked against the contract. */
    private JsonNode mini(String method, String path, @Nullable String json, int status, @Nullable String code) {
        HttpResponse<String> response = send(method, path, json);
        Settled.await(messages);
        TestHttp.assertMatchesContract(Request.Method.valueOf(method), path, response);
        if (code != null) {
            return TestHttp.problem(response, status, code);
        }
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? MissingNode.getInstance() : TestHttp.json(response);
    }
}
