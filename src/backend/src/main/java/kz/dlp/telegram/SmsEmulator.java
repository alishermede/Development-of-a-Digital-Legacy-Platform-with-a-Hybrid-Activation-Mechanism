package kz.dlp.telegram;

import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.SmsGateway;
import kz.dlp.shared.clock.SecurityClock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardRemove;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;

/**
 * The SMS emulator (stage plan, 3.2): {@link SmsGateway} through a second test bot. A test phone starts the emulator
 * bot once and shares its own contact; from then on, what the system would send to that number by SMS comes from the
 * emulator bot, marked "SMS". A number that never subscribed gets nothing, like a phone that is off, and the gateway
 * answers {@code NO_ADDRESS}. {@code dl.sms.emulator.drop-rate} drops that share of messages on purpose for the tests of
 * FR-NOT-13. Telegram accepting a message is not delivery, and both bots fail together with Telegram.
 */
@Component
class SmsEmulator implements SmsGateway {

    private static final Logger LOG = LoggerFactory.getLogger(SmsEmulator.class);
    private static final Pattern NUMBER = Pattern.compile("\\+7[0-9]{10}");

    private final SmsEmulatorTransport transport;
    private final SmsEmulatorNumbers numbers;
    private final SecurityClock clock;
    private final double dropRate;

    SmsEmulator(SmsEmulatorTransport transport, SmsEmulatorNumbers numbers, SecurityClock clock,
            @Value("${dl.sms.emulator.drop-rate:0}") double dropRate,
            @Value("${dl.sms.emulator.bot-token:}") String emulatorToken,
            @Value("${dl.telegram.bot-token:}") String botToken) {
        if (!(dropRate >= 0 && dropRate <= 1)) {
            throw new IllegalStateException("dl.sms.emulator.drop-rate must be between 0 and 1");
        }
        if (BotTokens.usable(emulatorToken) && emulatorToken.equals(botToken)) {
            throw new IllegalStateException(
                    "SMS_EMULATOR_BOT_TOKEN must be the token of a second bot: only one process may poll a bot");
        }
        this.transport = transport;
        this.numbers = numbers;
        this.clock = clock;
        this.dropRate = dropRate;
    }

    @Override
    public DeliveryResult send(String phone, String text) {
        try {
            return deliver(phone, text);
        } catch (RuntimeException failed) {
            // Neither the number nor the text goes into the log (NFR-SEC-07).
            LOG.error("An emulated SMS was not sent: {}", failed.getClass().getName());
            return DeliveryResult.transientFailure(DeliveryResult.Category.INTERNAL);
        }
    }

    private DeliveryResult deliver(String phone, String text) {
        Long telegramUserId = numbers.userOf(phone).orElse(null);
        if (telegramUserId == null) {
            return DeliveryResult.permanentFailure(DeliveryResult.Category.NO_ADDRESS);
        }
        if (dropRate > 0 && ThreadLocalRandom.current().nextDouble() < dropRate) {
            LOG.info("The SMS emulator dropped a message on purpose (drop rate {})", dropRate);
            return DeliveryResult.transientFailure(DeliveryResult.Category.DROPPED);
        }
        return transport.send(SendMessage.builder().chatId(telegramUserId).text("SMS\n\n" + text).build());
    }

    /** An update of the emulator bot: Start, the own contact, or /stop. */
    void handle(Update update) {
        if (!update.hasMessage()) {
            return;
        }
        Message message = update.getMessage();
        User from = message.getFrom();
        if (!message.isUserMessage() || from == null || Boolean.TRUE.equals(from.getIsBot())) {
            return;
        }
        Texts texts = Texts.of(from.getLanguageCode());
        long chatId = message.getChatId();
        if (message.hasContact()) {
            Long contactUserId = message.getContact().getUserId();
            if (contactUserId == null || !contactUserId.equals(from.getId())) {
                reply(chatId, texts.ownContactOnly, shareButton(texts));
                return;
            }
            String phone = "+" + message.getContact().getPhoneNumber().replaceAll("[^0-9]", "");
            if (!NUMBER.matcher(phone).matches()) {
                reply(chatId, texts.kazakhNumbersOnly, removeKeyboard());
                return;
            }
            numbers.subscribe(phone, from.getId(), clock.now());
            reply(chatId, texts.subscribed.formatted(masked(phone)), removeKeyboard());
        } else if (message.hasText() && message.getText().strip().equals("/stop")) {
            numbers.unsubscribe(from.getId());
            reply(chatId, texts.stopped, removeKeyboard());
        } else {
            reply(chatId, texts.welcome, shareButton(texts));
        }
    }

    private void reply(long chatId, String text, @Nullable ReplyKeyboard markup) {
        transport.send(SendMessage.builder().chatId(chatId).text(text).replyMarkup(markup).build());
    }

    private static ReplyKeyboardMarkup shareButton(Texts texts) {
        KeyboardButton share = KeyboardButton.builder().text(texts.shareNumber).requestContact(true).build();
        return ReplyKeyboardMarkup.builder().keyboardRow(new KeyboardRow(share)).resizeKeyboard(true)
                .oneTimeKeyboard(true).build();
    }

    private static ReplyKeyboardRemove removeKeyboard() {
        return ReplyKeyboardRemove.builder().removeKeyboard(true).build();
    }

    // The bot shows only the last four digits, as on a bank card.
    private static String masked(String phone) {
        return "+7••••••" + phone.substring(phone.length() - 4);
    }

    /** The emulator's texts. It is a development tool, so they are short. */
    private enum Texts {
        RU("""
                Это эмулятор SMS для тестов MURA. Настоящие SMS пока не отправляются: то, что система отправила бы на ваш номер по SMS, будет приходить сюда с пометкой «SMS».

                Чтобы подключить номер, нажмите кнопку ниже и поделитесь своим контактом. Остановить сообщения: /stop.""",
                "Поделиться своим номером",
                "Нужен ваш собственный контакт: нажмите кнопку ниже, не пересылайте чужой.",
                "Эмулятор принимает только номера +7.",
                "Номер %s подключён. Сообщения для него будут приходить сюда. Остановить сообщения: /stop.",
                "Номер отключён. Сообщения для него сюда больше не придут."),
        KK("""
                Бұл — MURA сынақтарына арналған SMS эмуляторы. Нақты SMS әзірге жіберілмейді: жүйе сіздің нөміріңізге SMS арқылы жіберетін хабар осында «SMS» белгісімен келеді.

                Нөмірді қосу үшін төмендегі түймені басып, өз контактіңізбен бөлісіңіз. Хабарламаларды тоқтату: /stop.""",
                "Өз нөміріммен бөлісу",
                "Өз контактіңіз керек: төмендегі түймені басыңыз, басқа адамның контактісін жібермеңіз.",
                "Эмулятор тек +7 нөмірлерін қабылдайды.",
                "%s нөмірі қосылды. Оған арналған хабарлар осында келеді. Хабарламаларды тоқтату: /stop.",
                "Нөмір өшірілді. Оған арналған хабарлар енді осында келмейді.");

        final String welcome;
        final String shareNumber;
        final String ownContactOnly;
        final String kazakhNumbersOnly;
        final String subscribed;
        final String stopped;

        Texts(String welcome, String shareNumber, String ownContactOnly, String kazakhNumbersOnly, String subscribed,
                String stopped) {
            this.welcome = welcome;
            this.shareNumber = shareNumber;
            this.ownContactOnly = ownContactOnly;
            this.kazakhNumbersOnly = kazakhNumbersOnly;
            this.subscribed = subscribed;
            this.stopped = stopped;
        }

        static Texts of(@Nullable String telegramLanguage) {
            return telegramLanguage != null && telegramLanguage.startsWith("kk") ? KK : RU;
        }
    }
}
