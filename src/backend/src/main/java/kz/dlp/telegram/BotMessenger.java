package kz.dlp.telegram;

import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.TelegramMessenger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.webapp.WebAppInfo;

/**
 * {@link TelegramMessenger} through the main bot. In a private chat the chat ID is the user ID. Many callers send inside
 * the transaction of a step, so an exception must not reach them: the step would roll back and send again every second.
 */
@Component
class BotMessenger implements TelegramMessenger {

    private static final Logger LOG = LoggerFactory.getLogger(BotMessenger.class);

    private final TelegramGateway telegram;

    BotMessenger(TelegramGateway telegram) {
        this.telegram = telegram;
    }

    @Override
    public DeliveryResult send(long telegramUserId, String text) {
        return deliver(SendMessage.builder().chatId(telegramUserId).text(text).build());
    }

    @Override
    public DeliveryResult sendWithAppButton(long telegramUserId, String text, String buttonText, String url) {
        InlineKeyboardButton button = InlineKeyboardButton.builder().text(buttonText).webApp(new WebAppInfo(url)).build();
        return deliver(SendMessage.builder().chatId(telegramUserId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(button)).build())
                .build());
    }

    @Override
    public DeliveryResult sendWithButton(long telegramUserId, String text, String buttonText, String callbackData) {
        InlineKeyboardButton button = InlineKeyboardButton.builder().text(buttonText).callbackData(callbackData).build();
        return deliver(SendMessage.builder().chatId(telegramUserId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(button)).build())
                .build());
    }

    private DeliveryResult deliver(SendMessage message) {
        try {
            return telegram.send(message);
        } catch (RuntimeException failed) {
            // Neither the chat nor the text goes into the log (NFR-SEC-07).
            LOG.error("A Telegram message was not sent: {}", failed.getClass().getName());
            return DeliveryResult.transientFailure(DeliveryResult.Category.INTERNAL);
        }
    }
}
