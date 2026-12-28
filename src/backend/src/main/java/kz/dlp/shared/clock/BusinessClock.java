package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Time of the activation process: check-in schedule and escalation, answer windows, waiting period and capsule
 * release delay. Equal to {@link SecurityClock} outside the {@code demo} profile; runs faster in it.
 * Never use it for a security decision.
 */
public interface BusinessClock {

    Instant now();

    /** The same time as a {@link Clock} in UTC, for APIs that take one. */
    Clock clock();

    /** True when this is the accelerated demo clock. */
    boolean demo();

    /**
     * The shortest answer window in business time: zero, and in the demo 15 seconds of real time, so a person can
     * still answer at 1 day = 10 seconds (contract, "Demo mode").
     */
    default Duration minimumWindow() {
        return Duration.ZERO;
    }
}
