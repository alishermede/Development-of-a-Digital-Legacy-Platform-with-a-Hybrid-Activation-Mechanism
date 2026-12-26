package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.SplitClocksTestConfiguration;
import kz.dlp.TestHttp;
import kz.dlp.TestInitData;
import kz.dlp.TestOwners;
import kz.dlp.TestPersons;
import kz.dlp.TestPersons.Holder;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;

/**
 * T-13 and T-16 (threat model): somebody took over the Telegram account of a trusted person, or has the bot token and
 * signs initData for anyone. For the server both look like the person, with valid and fresh initData. The key of the
 * person's phone is missing. Also the limits of guessing (T-24).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, SplitClocksTestConfiguration.class,
        TelegramTestConfiguration.class})
class StolenAccountTests {

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DueEventProcessor dueEvents;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    @Autowired
    TelegramTestConfiguration.RecordingEmailSender emails;

    @Autowired
    MessageQueue messages;

    ArmedOwner owner;
    String task;

    @BeforeEach
    void trustedPersonsAreAsked() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        telegram.accepting = true;
        emails.accepting = true;
        owner = new ArmedOwner(port, jdbc, clock, dueEvents, 2);
        owner.askTrustedPersons();
        task = "/api/v1/mini/confirmations/" + owner.id();
    }

    @Test
    void withoutThePhoneTheThiefCannotConfirm() {
        for (Holder person : owner.trusted) {
            Holder thief = new Holder(person.personId(), person.telegramUserId(), newKey());
            mini(thief, "POST", task, owner.confirmation(thief), 422, "SIGNATURE_INVALID");
        }
        stillWaitsForConfirmations(0);
    }

    /** The thief of every trusted account reports the keys lost and registers their own: the owner decides. */
    @Test
    void aKeyOfTheThiefCountsForNothing() {
        emails.sent.clear();
        for (Holder person : owner.trusted) {
            Holder thief = new Holder(person.personId(), person.telegramUserId(), newKey());
            // The task that the thief can read before: a confirmation for it, signed with the thief's key.
            String confirmation = owner.confirmation(thief);
            String key = "{\"publicKey\":\"" + b64(thief.publicKey()) + "\"}";
            mini(thief, "PUT", "/api/v1/mini/key", key, 409, "KEY_NOT_LOST");
            mini(thief, "POST", "/api/v1/mini/key/lost", null, 204, null);
            mini(thief, "PUT", "/api/v1/mini/key", key, 200, null);
            // The shares are sealed to the key on the stolen person's phone, so there is no task for the new key.
            mini(thief, "GET", task, null, 404, "NOT_FOUND");
            mini(thief, "POST", task, confirmation, 404, "NOT_FOUND");
        }
        stillWaitsForConfirmations(0);
        List<EmailMessage> told = emails.to("owner-" + owner.id() + "@example.kz");
        assertThat(told).as("a lost and a new key of each person").hasSizeGreaterThanOrEqualTo(4);
        for (var person : owner.client.expect(200, "GET", "/api/v1/persons", null)) {
            if (person.path("roles").toString().contains("TRUSTED_PERSON")) {
                assertThat(person.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
            }
        }
    }

    /** What the thief can do is to be in the way: the person's own confirmation is taken back. */
    @Test
    void theThiefCanTakeAConfirmationBackAndThePersonCanGiveItAgain() {
        Holder person = owner.trusted.getFirst();
        String confirmation = owner.confirmation(person);
        String activationId = owner.task(person).path("activationId").asString();
        mini(person, "POST", task, confirmation, 202, null);
        stillWaitsForConfirmations(1);
        mini(person, "DELETE", task + "?activationId=" + activationId, null, 204, null);
        stillWaitsForConfirmations(0);
        clock.tick(Duration.ofMinutes(11));
        mini(person, "POST", task, confirmation, 422, "ISSUED_AT_OUT_OF_RANGE");
        stillWaitsForConfirmations(0);
        mini(person, "POST", task, owner.confirmation(person), 202, null);
        stillWaitsForConfirmations(1);
    }

    /** A confirmation is bound to its sender: another trusted person cannot send it as their own. */
    @Test
    void theConfirmationOfOnePersonIsNotTheConfirmationOfAnother() {
        Holder first = owner.trusted.get(0);
        Holder second = owner.trusted.get(1);
        String confirmation = owner.confirmation(first);
        mini(first, "POST", task, confirmation, 202, null);
        mini(second, "POST", task, confirmation, 422, "SIGNATURE_INVALID");
        stillWaitsForConfirmations(1);
    }

    @Test
    void confirmationsAreLimitedToTwentyAnHourForEachTelegramUser() {
        Holder person = owner.trusted.getFirst();
        Holder thief = new Holder(person.personId(), person.telegramUserId(), newKey());
        String wrong = owner.confirmation(thief);
        for (int i = 0; i < 20; i++) {
            mini(thief, "POST", task, wrong, 422, "SIGNATURE_INVALID");
        }
        mini(thief, "POST", task, wrong, 429, "RATE_LIMITED");
        mini(owner.trusted.get(1), "POST", task, owner.confirmation(owner.trusted.get(1)), 202, null);
        clock.tick(Duration.ofHours(1));
        mini(person, "POST", task, owner.confirmation(person), 202, null);
    }

    /** While a check-in waits for its answer, a wrong link says nothing, and one address has thirty tries an hour. */
    @Test
    void checkInLinksCannotBeGuessed() {
        ArmedOwner asked = new ArmedOwner(port, jdbc, clock, dueEvents, 1);
        asked.firstCheckIn();
        SendMessage message = telegram.to(asked.telegramUserId).getLast();
        String real = ((InlineKeyboardMarkup) message.getReplyMarkup()).getKeyboard().getFirst().getFirst()
                .getCallbackData().substring("ci:".length());
        assertThat(Base64.getUrlDecoder().decode(real)).as("256 bits").hasSize(32);
        for (int i = 0; i < 30; i++) {
            assertThat(answer(Base64.getUrlEncoder().withoutPadding().encodeToString(TestOwners.bytes(32)),
                    "198.51.100.77")).isEqualTo(410);
        }
        assertThat(answer(real, "198.51.100.77")).as("the right one comes too late from this address").isEqualTo(429);
        assertThat(asked.activation().path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(answer(real, "198.51.100.78")).as("the owner from another address").isEqualTo(200);
        assertThat(asked.activation().path("state").asString()).isEqualTo("ACTIVE");
    }

    private int answer(String token, String address) {
        return TestHttp.send("POST", "http://127.0.0.1:" + port + "/api/v1/checkins/" + token + "/answer", null,
                "Origin", "https://stand.example.kz", "X-Forwarded-For", address).statusCode();
    }

    private void stillWaitsForConfirmations(int count) {
        owner.login();
        var state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).isEqualTo(count);
    }

    private void mini(Holder holder, String method, String path, String json, int status, String code) {
        TestPersons.mini(port, holder, clock.now(), method, path, json, status, code);
        Settled.await(messages);
    }

    private static Ed25519PrivateKeyParameters newKey() {
        return new Ed25519PrivateKeyParameters(new SecureRandom());
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
