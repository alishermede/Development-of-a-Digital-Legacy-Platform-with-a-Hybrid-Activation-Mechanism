package kz.dlp.shared.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import kz.dlp.contract.model.DemoClockAdvance;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.Test;

/** How {@code /dev/clock/advance} walks from event to event; the clock always reaches the end of the move. */
class DevControllerTests {

    static final Instant START = Instant.parse("2026-12-24T09:00:00Z");

    final DemoBusinessClock clock = new DemoBusinessClock(new MutableSecurityClock(START), BigDecimal.ONE);

    @Test
    void anEventThatAlwaysFailsDoesNotHoldTheMove() {
        Events events = new Events(START.plus(Duration.ofDays(2)), 0);
        new DevController(clock, events).advanceDemoClock(new DemoClockAdvance("P8D"));
        assertThat(events.runs).as("before the move, on arrival and at the end").isEqualTo(3);
        assertThat(clock.now()).isEqualTo(START.plus(Duration.ofDays(8)));
    }

    @Test
    void aLongMoveWithAnEventEveryHourStopsAtMostAThousandTimes() {
        Events events = new Events(START.plus(Duration.ofHours(1)), 1);
        new DevController(clock, events).advanceDemoClock(new DemoClockAdvance("P365D"));
        assertThat(events.runs).as("the stops, and a run before and after").isEqualTo(1002);
        assertThat(clock.now()).isEqualTo(START.plus(Duration.ofDays(365)));
    }

    /** One event: it fails and stays, or it is processed and due again an hour later. */
    private final class Events implements DueEventProcessor {

        private Instant due;
        private final int processed;
        int runs;

        Events(Instant due, int processed) {
            this.due = due;
            this.processed = processed;
        }

        @Override
        public Optional<Instant> nextDueAt() {
            return Optional.of(due).filter(time -> time.isAfter(clock.now()));
        }

        @Override
        public int processDue() {
            runs++;
            if (due.isAfter(clock.now())) {
                return 0;
            }
            due = due.plus(Duration.ofHours(processed));
            return processed;
        }
    }
}
