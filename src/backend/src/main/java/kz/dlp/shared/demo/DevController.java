package kz.dlp.shared.demo;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneOffset;
import kz.dlp.contract.api.DevApi;
import kz.dlp.contract.model.DemoClock;
import kz.dlp.contract.model.DemoClockAdvance;
import kz.dlp.contract.model.DemoClockSpeed;
import kz.dlp.shared.clock.DemoBusinessClock;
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

    private final DemoBusinessClock clock;

    DevController(DemoBusinessClock clock) {
        this.clock = clock;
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
     * Moves the business clock. The contract also asks to process the events that became due, in the calling thread
     * and in a fixed order; no module schedules events yet, so this comes with the activation process (DIP-38).
     */
    @Override
    public ResponseEntity<DemoClock> advanceDemoClock(DemoClockAdvance request) {
        try {
            clock.advance(Duration.parse(request.getDuration()));
        } catch (DateTimeException | IllegalArgumentException e) {
            throw ApiException.invalid("Invalid value: duration.");
        }
        return ResponseEntity.ok(view());
    }

    private DemoClock view() {
        return new DemoClock(clock.now().atOffset(ZoneOffset.UTC), clock.speed());
    }
}
