package kz.dlp.telegram;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

/**
 * Sends the bot's messages (ADR 0004). A successful call means only that Telegram accepted the message, not that it
 * reached the phone (section 3.2 of the plan, FR-NOT-13).
 */
interface TelegramGateway {

    /** Whether Telegram accepted the message. */
    boolean send(SendMessage message);

    /** The short answer Telegram shows after a button is pressed. */
    void answer(AnswerCallbackQuery answer);
}
