package kz.dlp.shared.clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class DemoBusinessClockTests {

    static final Instant START = Instant.parse("2026-12-24T09:00:00Z");
    static final BigDecimal DEFAULT_SPEED = BigDecimal.valueOf(8640);

    final MutableSecurityClock real = new MutableSecurityClock(START);
    final DemoBusinessClock business = new DemoBusinessClock(real, DEFAULT_SPEED);

    @Test
    void startsAtRealTime() {
        assertThat(business.now()).isEqualTo(START);
        assertThat(business.demo()).isTrue();
    }

    @Test
    void defaultSpeedMakesOneDayPassInTenSeconds() {
        real.tick(Duration.ofSeconds(10));

        assertThat(business.now()).isEqualTo(START.plus(Duration.ofDays(1)));
        assertThat(real.now()).isEqualTo(START.plusSeconds(10));
    }

    @Test
    void changingSpeedDoesNotMoveTimeBackOrForward() {
        real.tick(Duration.ofSeconds(10));
        Instant before = business.now();

        business.setSpeed(BigDecimal.ONE);
        assertThat(business.now()).isEqualTo(before);

        real.tick(Duration.ofSeconds(5));
        assertThat(business.now()).isEqualTo(before.plusSeconds(5));
    }

    @Test
    void fractionalSpeedIsExact() {
        business.setSpeed(new BigDecimal("1.5"));
        real.tick(Duration.ofSeconds(2));

        assertThat(business.now()).isEqualTo(START.plusSeconds(3));
    }

    @Test
    void advanceMovesOnlyBusinessTime() {
        business.advance(Duration.ofDays(3));

        assertThat(business.now()).isEqualTo(START.plus(Duration.ofDays(3)));
        assertThat(real.now()).isEqualTo(START);
    }

    @Test
    void advanceKeepsRunningAtTheSameSpeed() {
        real.tick(Duration.ofSeconds(10));
        business.advance(Duration.ofHours(1));
        real.tick(Duration.ofSeconds(10));

        assertThat(business.now()).isEqualTo(START.plus(Duration.ofDays(2)).plus(Duration.ofHours(1)));
    }

    @Test
    void advanceCannotPassTheLatestTime() {
        assertThatIllegalArgumentException().isThrownBy(() -> business.advance(Duration.ofDays(3_000_000)));
        assertThatIllegalArgumentException().isThrownBy(() -> business.advance(Duration.ofSeconds(Long.MAX_VALUE)));
        assertThat(business.now()).isEqualTo(START);

        business.advance(Duration.between(START, DemoBusinessClock.LATEST));
        assertThat(business.now()).isEqualTo(DemoBusinessClock.LATEST);
    }

    @Test
    void advanceToStopsAtItsTimeWhenAnotherCallMovesTheClockMeanwhile() {
        Instant target = START.plus(Duration.ofDays(1));
        AtomicReference<Runnable> meanwhile = new AtomicReference<>();
        DemoBusinessClock shared = new DemoBusinessClock(new SecurityClock() {
            @Override
            public Instant now() {
                Runnable other = meanwhile.getAndSet(null);
                if (other != null) {
                    other.run();
                }
                return START;
            }

            @Override
            public Clock clock() {
                return Clock.fixed(START, ZoneOffset.UTC);
            }
        }, BigDecimal.ONE);
        meanwhile.set(() -> shared.advanceTo(target));

        shared.advanceTo(target);
        assertThat(shared.now()).isEqualTo(target);

        shared.advanceTo(START);
        assertThat(shared.now()).as("never back").isEqualTo(target);
        assertThatIllegalArgumentException().isThrownBy(
                () -> shared.advanceTo(DemoBusinessClock.LATEST.plusSeconds(1)));
    }

    @Test
    void longRunAtMaximumSpeedDoesNotOverflow() {
        business.setSpeed(DemoBusinessClock.MAX_SPEED);
        real.tick(Duration.ofDays(30));

        assertThat(business.now()).isEqualTo(START.plus(Duration.ofDays(30L * 86_400)));
    }

    @Test
    void clockViewShowsBusinessTime() {
        real.tick(Duration.ofSeconds(10));

        assertThat(business.clock().instant()).isEqualTo(business.now());
        assertThat(business.clock().withZone(ZoneId.of("Asia/Almaty")).instant()).isEqualTo(business.now());
    }

    @Test
    void rejectsValuesOutsideTheContract() {
        assertThatIllegalArgumentException().isThrownBy(() -> business.setSpeed(BigDecimal.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> business.setSpeed(new BigDecimal("86401")));
        assertThatIllegalArgumentException().isThrownBy(() -> business.advance(Duration.ZERO));
        assertThatIllegalArgumentException().isThrownBy(() -> business.advance(Duration.ofSeconds(-1)));
        assertThat(business.speed()).isEqualByComparingTo(DEFAULT_SPEED);
    }
}
