package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Instant;

/** The only place that reads the system clock (ADR 0003). */
final class SystemSecurityClock implements SecurityClock {

    private final Clock system = Clock.systemUTC();

    @Override
    public Instant now() {
        return system.instant();
    }

    @Override
    public Clock clock() {
        return system;
    }
}
