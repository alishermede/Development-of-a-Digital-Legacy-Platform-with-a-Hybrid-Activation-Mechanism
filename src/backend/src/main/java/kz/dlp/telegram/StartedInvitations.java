package kz.dlp.telegram;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The invitation token each Telegram user last started the bot with, so that the contact they share next can be
 * compared with that invitation. Kept in memory for 1 hour of the real clock: after a restart, or later, the person
 * opens the link again. Only valid tokens are kept, so the map cannot be filled from outside.
 */
@Component
class StartedInvitations {

    static final Duration LIFETIME = Duration.ofHours(1);

    private record Started(String token, Instant at) {
    }

    private final Map<Long, Started> started = new ConcurrentHashMap<>();

    void remember(long telegramUserId, String token, Instant now) {
        started.values().removeIf(entry -> !entry.at().plus(LIFETIME).isAfter(now));
        started.put(telegramUserId, new Started(token, now));
    }

    @Nullable String token(long telegramUserId, Instant now) {
        Started entry = started.get(telegramUserId);
        return entry != null && entry.at().plus(LIFETIME).isAfter(now) ? entry.token() : null;
    }

    void forget(long telegramUserId) {
        started.remove(telegramUserId);
    }
}
