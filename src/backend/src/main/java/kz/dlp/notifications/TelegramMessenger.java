package kz.dlp.notifications;

/**
 * Sends messages of the main bot to a Telegram user who started it. The telegram module implements it, so modules
 * that notify people do not depend on the bot. An accepted message was only taken by Telegram (the
 * transport confirmation of FR-NOT-12), never that it was read. Never throws.
 */
public interface TelegramMessenger {

    DeliveryResult send(long telegramUserId, String text);

    /** A message with one button under it; pressing it sends {@code callbackData} back to the bot. */
    DeliveryResult sendWithButton(long telegramUserId, String text, String buttonText, String callbackData);

    /** A message with a button that opens the Mini App at {@code url}. */
    DeliveryResult sendWithAppButton(long telegramUserId, String text, String buttonText, String url);
}
