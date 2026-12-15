package kz.dlp.trust;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The key-check challenge each Telegram user was given last (FR-CRY-10): 32 random bytes, valid for 5 minutes of the
 * real clock, used up by any answer. Kept in memory: after a restart the Mini App asks for a new one. Only users with
 * a registered key get one, so the map cannot be filled from outside.
 */
@Component
class KeyCheckChallenges {

    static final Duration LIFETIME = Duration.ofMinutes(5);
    static final int BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    private record Issued(byte[] value, Instant expiresAt) {
    }

    private final Map<Long, Issued> issued = new ConcurrentHashMap<>();

    /** A new challenge; it replaces the previous one of this user. */
    PersonKeys.Challenge issue(long telegramUserId, Instant now) {
        issued.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
        byte[] value = new byte[BYTES];
        RANDOM.nextBytes(value);
        Instant expiresAt = now.plus(LIFETIME);
        issued.put(telegramUserId, new Issued(value, expiresAt));
        return new PersonKeys.Challenge(value.clone(), expiresAt);
    }

    /** Uses up the user's challenge; whether it was this one and still valid. */
    boolean use(long telegramUserId, byte[] value, Instant now) {
        Issued entry = issued.remove(telegramUserId);
        return entry != null && entry.expiresAt().isAfter(now) && MessageDigest.isEqual(entry.value(), value);
    }

    void forget(long telegramUserId) {
        issued.remove(telegramUserId);
    }
}
