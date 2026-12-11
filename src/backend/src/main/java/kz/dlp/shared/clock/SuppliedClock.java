package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/** A {@link Clock} view of one of the two clocks. */
final class SuppliedClock extends Clock {

    private final Supplier<Instant> time;
    private final ZoneId zone;

    SuppliedClock(Supplier<Instant> time) {
        this(time, ZoneOffset.UTC);
    }

    private SuppliedClock(Supplier<Instant> time, ZoneId zone) {
        this.time = time;
        this.zone = zone;
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new SuppliedClock(time, zone);
    }

    @Override
    public Instant instant() {
        return time.get();
    }
}
