package kz.dlp.telegram;

import kz.dlp.notifications.TelegramMessenger;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.webapp.WebAppInfo;

/** {@link TelegramMessenger} through the main bot. In a private chat the chat ID is the user ID. */
@Component
class BotMessenger implements TelegramMessenger {

    private final TelegramGateway telegram;

    BotMessenger(TelegramGateway telegram) {
        this.telegram = telegram;
    }

    @Override
    public boolean send(long telegramUserId, String text) {
        return telegram.send(SendMessage.builder().chatId(telegramUserId).text(text).build());
    }

    @Override
    public boolean sendWithAppButton(long telegramUserId, String text, String buttonText, String url) {
        InlineKeyboardButton button = InlineKeyboardButton.builder().text(buttonText).webApp(new WebAppInfo(url)).build();
        return telegram.send(SendMessage.builder().chatId(telegramUserId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(button)).build())
                .build());
    }

    @Override
    public boolean sendWithButton(long telegramUserId, String text, String buttonText, String callbackData) {
        InlineKeyboardButton button = InlineKeyboardButton.builder().text(buttonText).callbackData(callbackData).build();
        return telegram.send(SendMessage.builder().chatId(telegramUserId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(button)).build())
                .build());
    }
}
