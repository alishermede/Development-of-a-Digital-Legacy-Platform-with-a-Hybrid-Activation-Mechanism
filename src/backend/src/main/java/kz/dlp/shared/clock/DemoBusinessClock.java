package kz.dlp.shared.clock;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Accelerated business time for the {@code demo} profile (ADR 0003, contract "Demo mode").
 * Starts at the current real time and runs {@code speed} times faster than {@link SecurityClock};
 * the default speed 8640 makes 1 day pass in 10 seconds. The arithmetic is exact, so long runs do not drift.
 */
public final class DemoBusinessClock implements BusinessClock {

    public static final BigDecimal MIN_SPEED = BigDecimal.ONE;
    public static final BigDecimal MAX_SPEED = BigDecimal.valueOf(86_400);
    /** Later times need a sign and more than four year digits in ISO 8601, which clients do not expect. */
    public static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    private static final String TOO_FAR = "Business time cannot pass " + LATEST;

    private static final BigInteger NANOS_PER_SECOND = BigInteger.valueOf(1_000_000_000L);

    /** Business time {@code businessAnchor} corresponds to real time {@code realAnchor}. */
    private record State(Instant realAnchor, Instant businessAnchor, BigDecimal speed) {
    }

    private final SecurityClock real;
    private final AtomicReference<State> state;
    private final Clock clock = new SuppliedClock(this::now);

    public DemoBusinessClock(SecurityClock real, BigDecimal speed) {
        checkSpeed(speed);
        this.real = real;
        Instant start = real.now();
        this.state = new AtomicReference<>(new State(start, start, speed));
    }

    @Override
    public Instant now() {
        return businessTime(state.get(), real.now());
    }

    @Override
    public Clock clock() {
        return clock;
    }

    @Override
    public boolean demo() {
        return true;
    }

    public BigDecimal speed() {
        return state.get().speed();
    }

    /** Every answer window lasts at least this long in real time (contract, "Demo mode"). */
    public static final Duration MIN_REAL_WINDOW = Duration.ofSeconds(15);

    @Override
    public Duration minimumWindow() {
        BigDecimal nanos = BigDecimal.valueOf(MIN_REAL_WINDOW.toNanos()).multiply(speed());
        return Duration.ofNanos(nanos.min(BigDecimal.valueOf(Long.MAX_VALUE)).longValueExact());
    }

    /** Changes the speed from now on; business time does not jump. */
    public void setSpeed(BigDecimal speed) {
        checkSpeed(speed);
        state.updateAndGet(current -> {
            Instant realNow = real.now();
            return new State(realNow, businessTime(current, realNow), speed);
        });
    }

    /**
     * Moves business time forward; real time is not affected. Business time cannot pass {@link #LATEST}, so a huge
     * duration is rejected instead of breaking every later call.
     */
    public void advance(Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Duration must be greater than zero");
        }
        state.updateAndGet(current -> {
            Instant realNow = real.now();
            Instant moved;
            try {
                moved = businessTime(current, realNow).plus(duration);
            } catch (DateTimeException | ArithmeticException e) {
                throw new IllegalArgumentException(TOO_FAR, e);
            }
            if (moved.isAfter(LATEST)) {
                throw new IllegalArgumentException(TOO_FAR);
            }
            return new State(realNow, moved, current.speed());
        });
    }

    /** The business time after this duration, if {@link #advance} would accept it; nothing moves. */
    public Instant after(Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("Duration must be greater than zero");
        }
        Instant target;
        try {
            target = now().plus(duration);
        } catch (DateTimeException | ArithmeticException e) {
            throw new IllegalArgumentException(TOO_FAR, e);
        }
        if (target.isAfter(LATEST)) {
            throw new IllegalArgumentException(TOO_FAR);
        }
        return target;
    }

    /** Moves business time forward to this time; nothing happens when it has already passed. */
    public void advanceTo(Instant time) {
        if (time.isAfter(LATEST)) {
            throw new IllegalArgumentException(TOO_FAR);
        }
        state.updateAndGet(current -> {
            Instant realNow = real.now();
            return businessTime(current, realNow).isBefore(time) ? new State(realNow, time, current.speed()) : current;
        });
    }

    private static Instant businessTime(State state, Instant realNow) {
        BigInteger realNanos = BigInteger.valueOf(Duration.between(state.realAnchor(), realNow).toNanos());
        BigInteger[] scaled = new BigDecimal(realNanos).multiply(state.speed()).toBigInteger()
                .divideAndRemainder(NANOS_PER_SECOND);
        return state.businessAnchor().plusSeconds(scaled[0].longValueExact()).plusNanos(scaled[1].longValue());
    }

    private static void checkSpeed(BigDecimal speed) {
        if (speed == null || speed.compareTo(MIN_SPEED) < 0 || speed.compareTo(MAX_SPEED) > 0) {
            throw new IllegalArgumentException("Speed must be between 1 and 86400");
        }
    }
}
