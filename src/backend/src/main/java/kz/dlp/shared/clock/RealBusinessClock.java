package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Instant;

/** Business time outside the demo profile: the same as security time. */
final class RealBusinessClock implements BusinessClock {

    private final SecurityClock real;

    RealBusinessClock(SecurityClock real) {
        this.real = real;
    }

    @Override
    public Instant now() {
        return real.now();
    }

    @Override
    public Clock clock() {
        return real.clock();
    }

    @Override
    public boolean demo() {
        return false;
    }
}
