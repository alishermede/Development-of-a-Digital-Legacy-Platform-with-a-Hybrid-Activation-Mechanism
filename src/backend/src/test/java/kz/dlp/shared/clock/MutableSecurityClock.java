package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Security clock for tests: stands still until a test moves it, or also runs like a real clock ({@link #running}). */
public final class MutableSecurityClock implements SecurityClock {

    private final AtomicReference<Instant> now;
    private final LongSupplier elapsedNanos;

    public MutableSecurityClock(Instant start) {
        this(start, () -> 0);
    }

    private MutableSecurityClock(Instant start, LongSupplier elapsedNanos) {
        this.now = new AtomicReference<>(start);
        this.elapsedNanos = elapsedNanos;
    }

    /** A clock that runs at the speed of real time from {@code start}; {@link #tick} moves it further forward. */
    public static MutableSecurityClock running(Instant start) {
        long started = System.nanoTime();
        return new MutableSecurityClock(start, () -> System.nanoTime() - started);
    }

    public void tick(Duration duration) {
        now.updateAndGet(current -> current.plus(duration));
    }

    @Override
    public Instant now() {
        return now.get().plusNanos(elapsedNanos.getAsLong());
    }

    @Override
    public Clock clock() {
        return new SuppliedClock(this::now);
    }
}
