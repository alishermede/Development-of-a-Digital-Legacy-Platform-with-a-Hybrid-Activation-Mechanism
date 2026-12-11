package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/** Security clock for tests: stands still until a test moves it. */
public final class MutableSecurityClock implements SecurityClock {

    private final AtomicReference<Instant> now;

    public MutableSecurityClock(Instant start) {
        this.now = new AtomicReference<>(start);
    }

    public void tick(Duration duration) {
        now.updateAndGet(current -> current.plus(duration));
    }

    @Override
    public Instant now() {
        return now.get();
    }

    @Override
    public Clock clock() {
        return new SuppliedClock(this::now);
    }
}
