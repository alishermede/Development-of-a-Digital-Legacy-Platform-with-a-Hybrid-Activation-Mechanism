package kz.dlp.trust;

import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Links that open the bot with an invitation token ({@code InvitationCreated.botLink}). The bot's username comes from
 * {@code DL_TELEGRAM_BOT_USERNAME}: every stand has its own test bot, so there is no default.
 */
@Component
class InvitationLinks {

    // Telegram usernames: 5 to 32 Latin letters, digits and underscores, starting with a letter.
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{4,31}");

    private final String botUsername;

    InvitationLinks(@Value("${dl.telegram.bot-username}") String botUsername) {
        if (!USERNAME.matcher(botUsername).matches()) {
            throw new IllegalStateException("Set DL_TELEGRAM_BOT_USERNAME to the username of the stand's test bot,"
                    + " without @");
        }
        this.botUsername = botUsername;
    }

    /** The bot itself, for an SMS to a person who already accepted. */
    String bot() {
        return "https://t.me/" + botUsername;
    }

    /** The start parameter is {@code inv_} and the token: 47 characters, within Telegram's 64. */
    String link(String token) {
        return "https://t.me/" + botUsername + "?start=inv_" + token;
    }
}
