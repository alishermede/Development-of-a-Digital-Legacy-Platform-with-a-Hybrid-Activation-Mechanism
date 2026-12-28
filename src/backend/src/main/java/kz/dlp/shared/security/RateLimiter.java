package kz.dlp.shared.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.error.ApiException;
import org.springframework.stereotype.Component;

/**
 * Counts attempts per key in fixed windows of the real clock and answers 429 {@code RATE_LIMITED} with
 * {@code Retry-After} when a key has used its limit (NFR-SEC-05). A key is, for example, an email address or a
 * client address; the counters live in memory and start again with the application.
 *
 * <p>{@link #acquire} counts an attempt before the work, in one atomic step, so parallel requests cannot pass the
 * limit together. Operations that count only failures, such as login, call {@link #refund} after a success, so an
 * owner who logs in correctly is never blocked.
 */
@Component
public class RateLimiter {

    /**
     * A limit: at most {@code max} attempts per {@code window}, which is at most an hour. The name keeps the counters
     * of limits apart.
     */
    public record Limit(String name, int max, Duration window) {
        public Limit {
            if (max < 1 || window.isNegative() || window.isZero() || window.compareTo(MAX_WINDOW) > 0) {
                throw new IllegalArgumentException("A limit allows at least one attempt in at most an hour");
            }
        }
    }

    static final Duration MAX_WINDOW = Duration.ofHours(1);

    private record Window(Instant start, int count) {
    }

    // Removes expired windows when the map grows, so that many different keys cannot fill the memory.
    private static final int CLEAN_UP_ABOVE = 10_000;

    private final SecurityClock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    RateLimiter(SecurityClock clock) {
        this.clock = clock;
    }

    /**
     * Counts an attempt of the key; 429 if the key has already used the limit in the current window. A refused
     * attempt is not counted, so the window ends when {@code Retry-After} says.
     */
    public void acquire(Limit limit, String key) {
        Instant now = clock.now();
        if (windows.size() > CLEAN_UP_ABOVE) {
            windows.entrySet().removeIf(e -> !e.getValue().start().plus(MAX_WINDOW).isAfter(now));
        }
        boolean[] refused = {false};
        Window window = windows.compute(id(limit, key), (id, old) -> {
            if (old == null || expired(old, limit, now)) {
                return new Window(now, 1);
            }
            if (old.count() >= limit.max()) {
                refused[0] = true;
                return old;
            }
            return new Window(old.start(), old.count() + 1);
        });
        if (refused[0]) {
            throw ApiException.rateLimited(Duration.between(now, window.start().plus(limit.window())));
        }
    }

    /** Takes back an attempt of the key that {@link #acquire} counted, for an attempt that succeeded. */
    public void refund(Limit limit, String key) {
        Instant now = clock.now();
        windows.computeIfPresent(id(limit, key), (id, old) -> expired(old, limit, now) || old.count() <= 1
                ? null : new Window(old.start(), old.count() - 1));
    }

    private static boolean expired(Window window, Limit limit, Instant now) {
        return !window.start().plus(limit.window()).isAfter(now);
    }

    private static String id(Limit limit, String key) {
        return limit.name() + '\u0000' + key;
    }
}
