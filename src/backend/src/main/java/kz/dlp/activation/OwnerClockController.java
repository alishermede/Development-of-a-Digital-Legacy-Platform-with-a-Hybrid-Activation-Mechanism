package kz.dlp.activation;

import java.time.ZoneOffset;
import kz.dlp.contract.api.OwnerClockApi;
import kz.dlp.contract.model.OwnerClock;
import kz.dlp.contract.model.OwnerClockAdvance;
import kz.dlp.contract.model.OwnerClockEvent;
import kz.dlp.shared.security.CurrentOwner;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The owner's clock of the demo profile (contract v0.9.0). Without the profile the paths do not exist; with it they
 * are reached through the public address with the owner session, and move only the caller's process.
 */
@RestController
@Profile("demo")
class OwnerClockController implements OwnerClockApi {

    private final OwnerClocks clocks;

    OwnerClockController(OwnerClocks clocks) {
        this.clocks = clocks;
    }

    @Override
    public ResponseEntity<OwnerClock> getOwnerClock() {
        return ResponseEntity.ok(body(clocks.view(CurrentOwner.id())));
    }

    @Override
    public ResponseEntity<OwnerClock> advanceOwnerClock(OwnerClockAdvance ownerClockAdvance) {
        return ResponseEntity.ok(body(clocks.advance(CurrentOwner.id(), ownerClockAdvance.getDays())));
    }

    @Override
    public ResponseEntity<OwnerClock> advanceOwnerClockToNextEvent() {
        return ResponseEntity.ok(body(clocks.toNextEvent(CurrentOwner.id())));
    }

    private static OwnerClock body(OwnerClocks.View view) {
        OwnerClock clock = new OwnerClock(view.now().atOffset(ZoneOffset.UTC), view.speed(),
                OwnerClocks.iso(view.movedBy()));
        if (view.next() != null) {
            clock.setNextEvent(new OwnerClockEvent(OwnerClockEvent.TypeEnum.fromValue(view.next().type()),
                    view.next().at().atOffset(ZoneOffset.UTC)));
        }
        return clock;
    }
}
