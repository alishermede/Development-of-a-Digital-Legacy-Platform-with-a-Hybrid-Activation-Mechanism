package kz.dlp.shared.clock;

import java.time.Instant;
import java.util.Optional;

/**
 * Processes the events of the activation process whose business time has come (ADR 0003): implemented by the
 * activation module, called by its periodic job and by {@code /dev/clock/advance} in the calling thread.
 */
public interface DueEventProcessor {

    /** The first due time after now; events that are due already are left to {@link #processDue}. */
    Optional<Instant> nextDueAt();

    /**
     * Processes every due event in the order of the contract; the number processed. After a failed event the other
     * events of its owner wait for the next run; those of other owners do not.
     */
    int processDue();
}
