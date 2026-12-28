package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/** Business clock for tests that must tell the two clocks apart: the security clock plus a lead, zero at first. */
public final class MutableBusinessClock implements BusinessClock {

    private final SecurityClock real;
    private final AtomicReference<Duration> lead = new AtomicReference<>(Duration.ZERO);

    public MutableBusinessClock(SecurityClock real) {
        this.real = real;
    }

    /** How far business time is ahead of real time, as in the accelerated demo. */
    public void lead(Duration duration) {
        lead.set(duration);
    }

    @Override
    public Instant now() {
        return real.now().plus(lead.get());
    }

    @Override
    public Clock clock() {
        return new SuppliedClock(this::now);
    }

    @Override
    public boolean demo() {
        return false;
    }
}
