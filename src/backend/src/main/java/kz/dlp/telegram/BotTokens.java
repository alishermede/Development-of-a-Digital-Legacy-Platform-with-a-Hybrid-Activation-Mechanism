package kz.dlp.telegram;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * The bot token from {@code TELEGRAM_BOT_TOKEN}. A value that cannot be a token, such as the placeholder of
 * {@code config/.env.example}, counts as none: the bot stays off and every Mini App request gets 401, instead of
 * polling Telegram with a wrong token.
 */
final class BotTokens {

    // The bot's numeric ID, a colon and the secret part.
    private static final Pattern TOKEN = Pattern.compile("[0-9]{3,}:[A-Za-z0-9_-]{10,}");

    private BotTokens() {
    }

    static boolean usable(@Nullable String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    /** Long polling runs when it is switched on and the token is usable (ADR 0004). */
    static final class Polling implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return context.getEnvironment().getProperty("dl.telegram.long-polling", Boolean.class, true)
                    && usable(context.getEnvironment().getProperty("dl.telegram.bot-token"));
        }
    }
}
