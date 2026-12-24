package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import kz.dlp.shared.clock.BusinessClock;
import org.jspecify.annotations.Nullable;

/**
 * When a due event counts as late (section 13.4): it is processed more than the tolerance after its due time. While
 * the server was down, the owner could not be warned, answer or cancel, so a late event does not count against the
 * owner. A shorter delay changes nothing (NFR-REL-01), and an outage that ends within it is not seen: section 13.4
 * lists what this allows.
 */
final class LateEvents {

    /** NFR-REL-01: a timer fires at most this long after its due time. */
    static final Duration TOLERANCE = Duration.ofHours(1);

    private LateEvents() {
    }

    /**
     * One hour of business time, or the shortest answer window when that is longer: at the speed of the demo one tick
     * of the job is already 2.4 business hours.
     */
    static Duration tolerance(BusinessClock business) {
        Duration minimum = business.minimumWindow();
        return minimum.compareTo(TOLERANCE) > 0 ? minimum : TOLERANCE;
    }

    /** Whether an event that was due at this time is processed too late. */
    static boolean late(@Nullable Instant dueAt, BusinessClock business) {
        return dueAt != null && dueAt.plus(tolerance(business)).isBefore(business.now());
    }
}
