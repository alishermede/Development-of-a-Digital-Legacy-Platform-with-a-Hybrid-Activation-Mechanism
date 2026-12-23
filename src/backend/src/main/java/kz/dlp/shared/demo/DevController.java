package kz.dlp.shared.demo;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import kz.dlp.contract.api.DevApi;
import kz.dlp.contract.model.DemoClock;
import kz.dlp.contract.model.DemoClockAdvance;
import kz.dlp.contract.model.DemoClockSpeed;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.error.ApiException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * Business clock control for the demo. The generated interface already checks the range of the speed and the form
 * of the duration; this class rejects what the contract's schema cannot express: a zero duration and a business time
 * after {@link DemoBusinessClock#LATEST}.
 */
@RestController
@Profile("demo")
class DevController implements DevApi {

    /** A guard against a long move with an event every hour; after it the clock jumps to the end of the move. */
    static final int MAX_STOPS = 10_000;

    private final DemoBusinessClock clock;
    private final DueEventProcessor dueEvents;

    DevController(DemoBusinessClock clock, DueEventProcessor dueEvents) {
        this.clock = clock;
        this.dueEvents = dueEvents;
    }

    @Override
    public ResponseEntity<DemoClock> getDemoClock() {
        return ResponseEntity.ok(view());
    }

    @Override
    public ResponseEntity<DemoClock> setDemoClockSpeed(DemoClockSpeed request) {
        try {
            clock.setSpeed(request.getSpeed());
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("Invalid value: speed.");
        }
        return ResponseEntity.ok(view());
    }

    /**
     * Moves the business clock and processes the events that became due, in the calling thread and in the order of
     * the contract (ADR 0003, ADR 0005 point 5). The clock stops at every event on the way, so each one is processed
     * at its own time: one jump would look like a server that was down, and a waiting period would start again.
     */
    @Override
    public ResponseEntity<DemoClock> advanceDemoClock(DemoClockAdvance request) {
        Instant target;
        try {
            target = clock.after(Duration.parse(request.getDuration()));
        } catch (DateTimeException | IllegalArgumentException e) {
            throw ApiException.invalid("Invalid value: duration.");
        }
        Instant last = null;
        for (int stops = 0; stops < MAX_STOPS; stops++) {
            Instant next = dueEvents.nextDueAt().orElse(null);
            if (next == null || next.isAfter(target)) {
                break;
            }
            clock.advanceTo(next);
            if (dueEvents.processDue() == 0 && next.equals(last)) {
                // The event failed and stays in the queue; the next run tries it again.
                break;
            }
            last = next;
        }
        clock.advanceTo(target);
        dueEvents.processDue();
        return ResponseEntity.ok(view());
    }

    private DemoClock view() {
        return new DemoClock(clock.now().atOffset(ZoneOffset.UTC), clock.speed());
    }
}
