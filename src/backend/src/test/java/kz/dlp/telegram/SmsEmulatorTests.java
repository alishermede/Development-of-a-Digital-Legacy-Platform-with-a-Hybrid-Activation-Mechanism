package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardRemove;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The SMS emulator (stage plan, 3.2): a test phone subscribes its own number in the emulator bot, and the invitation
 * SMS of that number arrives there. The emulator bot's messages are recorded instead of sent.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class SmsEmulatorTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SmsEmulator emulator;

    @Autowired
    TelegramTestConfiguration.RecordingSmsTransport sms;

    OwnerClient owner;
    long person;
    String phone;

    @BeforeEach
    void ownerAndPhone() {
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now(), "Алексей"));
        person = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        phone = "+7705" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        sms.sent.clear();
    }

    @Test
    void theEmulatorSubscribesOnlyTheSendersOwnKazakhNumber() {
        emulator.handle(update(person, "ru", "\"text\":\"/start\""));
        SendMessage welcome = only();
        assertThat(welcome.getText()).startsWith("Это эмулятор SMS для тестов MURA");
        KeyboardButton share = ((ReplyKeyboardMarkup) welcome.getReplyMarkup()).getKeyboard().getFirst().getFirst();
        assertThat(share.getRequestContact()).isTrue();

        emulator.handle(update(person, "ru", contact(phone, person + 1)));
        assertThat(only().getText()).startsWith("Нужен ваш собственный контакт");
        emulator.handle(update(person, "ru", "\"contact\":{\"phone_number\":\"" + phone + "\",\"first_name\":\"A\"}"));
        assertThat(only().getText()).startsWith("Нужен ваш собственный контакт");
        emulator.handle(update(person, "ru", contact("+15551234567", person)));
        assertThat(only().getText()).isEqualTo("Эмулятор принимает только номера +7.");
        assertThat(subscriber(phone)).isEmpty();

        emulator.handle(update(person, "ru", contact(phone.substring(1), person)));
        SendMessage subscribed = only();
        assertThat(subscribed.getText()).startsWith("Номер +7••••••" + phone.substring(8) + " подключён")
                .doesNotContain(phone);
        assertThat(subscribed.getReplyMarkup()).isInstanceOf(ReplyKeyboardRemove.class);
        assertThat(subscriber(phone)).hasValue(person);

        String another = "+7706" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        emulator.handle(update(person, "ru", contact(another, person)));
        assertThat(subscriber(phone)).as("one number per Telegram user").isEmpty();
        assertThat(subscriber(another)).hasValue(person);

        sms.sent.clear();
        emulator.handle(update(person, "ru", "\"text\":\"/stop\""));
        assertThat(only().getText()).startsWith("Номер отключён");
        assertThat(subscriber(another)).isEmpty();
    }

    @Test
    void aKazakhTelegramGetsKazakhTexts() {
        emulator.handle(update(person, "kk", "\"text\":\"/start\""));
        assertThat(only().getText()).startsWith("Бұл — MURA сынақтарына арналған SMS эмуляторы");
    }

    @Test
    void anInvitationGoesAsAnEmulatedSmsToASubscribedNumber() {
        subscribe(person, phone);
        JsonNode created = owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"TRUSTED_PERSON\",\"RECIPIENT\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}");
        assertThat(created.path("smsSent").asBoolean()).isTrue();
        SendMessage message = only();
        assertThat(message.getChatId()).isEqualTo(Long.toString(person));
        assertThat(message.getText()).isEqualTo("SMS\n\nMURA: Алексей приглашает вас стать доверенным лицом и "
                + "получателем. Участие добровольное. Подробности в Telegram: " + created.path("botLink").asString());

        String personId = created.path("personId").asString();
        JsonNode resent = owner.expect(201, "POST", "/api/v1/persons/" + personId + "/resend", null);
        assertThat(resent.path("smsSent").asBoolean()).isTrue();
        assertThat(only().getText()).endsWith(resent.path("botLink").asString())
                .doesNotContain(created.path("botLink").asString());
    }

    @Test
    void aNumberThatNeverSubscribedGetsNoSms() {
        JsonNode created = owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}");
        assertThat(created.path("smsSent").asBoolean()).isFalse();
        assertThat(sms.sent).isEmpty();
    }

    @Test
    void aKazakhOwnerSendsTheSmsInKazakh() {
        jdbc.sql("update owner set language = 'kk' where id = ?").param(owner.owner().id()).update();
        subscribe(person, phone);
        JsonNode created = owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"TRUSTED_PERSON\"],\"name\":\"Айгерим\",\"phone\":\"" + phone + "\"}");
        assertThat(only().getText()).isEqualTo("SMS\n\nMURA: Алексей сізді сенімді адам болуға шақырады. "
                + "Қатысу ерікті. Толығырақ Telegram-да: " + created.path("botLink").asString());
    }

    // Helpers

    private void subscribe(long telegramUserId, String number) {
        emulator.handle(update(telegramUserId, "ru", contact(number, telegramUserId)));
        sms.sent.clear();
    }

    private Optional<Long> subscriber(String number) {
        return jdbc.sql("select telegram_user_id from sms_emulator_number where phone = ?").param(number)
                .query(Long.class).optional();
    }

    private static String contact(String number, long contactUserId) {
        return "\"contact\":{\"phone_number\":\"" + number + "\",\"first_name\":\"A\",\"user_id\":" + contactUserId
                + "}";
    }

    private Update update(long telegramUserId, String language, String content) {
        return JSON.readValue("""
                {"update_id":1,"message":{"message_id":1,"date":%d,"chat":{"id":%d,"type":"private"},
                 "from":{"id":%d,"is_bot":false,"first_name":"A","language_code":"%s"},%s}}"""
                .formatted(clock.now().getEpochSecond(), telegramUserId, telegramUserId, language, content),
                Update.class);
    }

    private SendMessage only() {
        List<SendMessage> sent = List.copyOf(sms.sent);
        assertThat(sent).hasSize(1);
        sms.sent.clear();
        return sent.getFirst();
    }
}
