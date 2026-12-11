package kz.dlp.shared.clock;

import java.time.Clock;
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
}
