package kz.dlp.shared.clock;

/**
 * Processes the events of the activation process whose business time has come (ADR 0003): implemented by the
 * activation module, called by its periodic job and by {@code /dev/clock/advance} in the calling thread.
 */
public interface DueEventProcessor {

    /** Processes every due event in the order of the contract; the number processed. */
    int processDue();
}
