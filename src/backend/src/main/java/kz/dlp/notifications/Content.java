package kz.dlp.notifications;

import org.jspecify.annotations.Nullable;

/**
 * What one channel gets of a message. The subject is for emails; a button is for Telegram and sends
 * {@code callbackData} back to the bot or opens the Mini App at {@code appUrl}. It never holds the address.
 */
public record Content(Channel channel, @Nullable String subject, String text, @Nullable String button,
        @Nullable String callbackData, @Nullable String appUrl) {

    public static Content email(String subject, String text) {
        return new Content(Channel.EMAIL, subject, text, null, null, null);
    }

    public static Content telegram(String text) {
        return new Content(Channel.TELEGRAM, null, text, null, null, null);
    }

    public static Content telegramButton(String text, String button, String callbackData) {
        return new Content(Channel.TELEGRAM, null, text, button, callbackData, null);
    }

    public static Content telegramApp(String text, String button, String appUrl) {
        return new Content(Channel.TELEGRAM, null, text, button, null, appUrl);
    }

    public static Content sms(String text) {
        return new Content(Channel.SMS, null, text, null, null, null);
    }

    /** Without the text, which may hold a name or a link with a token (NFR-SEC-07). */
    @Override
    public String toString() {
        return "Content[" + channel + "]";
    }
}
