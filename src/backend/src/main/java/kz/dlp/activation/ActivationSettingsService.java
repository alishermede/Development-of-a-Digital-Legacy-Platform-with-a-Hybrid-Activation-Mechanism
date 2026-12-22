package kz.dlp.activation;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.UUID;
import kz.dlp.capsules.SharesCommitted;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.ActivationPhase;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.trust.TrustChanged;
import kz.dlp.trust.TrustNetwork;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-level activation settings (FR-ACT-14): check-in interval, time and channels, k and the waiting period.
 * Settings change only outside CHECK_IN_PENDING, AWAITING_CONFIRMATION and WAITING_PERIOD, and never after the release.
 */
@Service
public class ActivationSettingsService {

    static final ActivationSettingsStore.Settings DEFAULTS =
            new ActivationSettingsStore.Settings(30, "10:00", "Asia/Almaty", false, true, TrustNetwork.DEFAULT_K, 7);

    private final ActivationSettingsStore store;
    private final TrustNetwork trust;
    private final OwnerLock ownerLock;
    private final ActivationPhase phase;
    private final ApplicationEventPublisher events;
    private final SecurityClock clock;

    ActivationSettingsService(ActivationSettingsStore store, TrustNetwork trust, OwnerLock ownerLock,
            ActivationPhase phase, SecurityClock clock, ApplicationEventPublisher events) {
        this.phase = phase;
        this.events = events;
        this.store = store;
        this.trust = trust;
        this.ownerLock = ownerLock;
        this.clock = clock;
    }

    ActivationSettingsStore.Settings settings(UUID ownerId) {
        return store.find(ownerId).orElseGet(() -> {
            return new ActivationSettingsStore.Settings(DEFAULTS.checkInIntervalDays(), DEFAULTS.checkInTime(),
                    DEFAULTS.timeZone(), DEFAULTS.sms(), DEFAULTS.telegram(), trust.k(ownerId),
                    DEFAULTS.waitingPeriodDays());
        });
    }

    /** Saves the settings; a new k makes the share sets out of date, which readiness shows. */
    @Transactional
    void save(UUID ownerId, ActivationSettingsStore.Settings settings) {
        try {
            ZoneId.of(settings.timeZone());
        } catch (DateTimeException e) {
            throw ApiException.invalid("Invalid value: timeZone.");
        }
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        store.save(ownerId, settings, clock.now());
        // A larger k may leave ACTIVE with too few trusted persons who can confirm (section 7.5).
        events.publishEvent(new TrustChanged(ownerId));
    }

    /**
     * The first commit of shares: the settings in force are saved, so an invitation or a removal later cannot change
     * the k that the owner's shares were made with. Saved settings stay as they are. Runs in the transaction of the
     * commit, under the owner lock.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void sharesCommitted(SharesCommitted event) {
        if (store.find(event.ownerId()).isEmpty()) {
            store.save(event.ownerId(), settings(event.ownerId()), clock.now());
        }
    }

    /** Business days of silence before the process starts (FR-ACT-03): the interval, then reminders after 2 and 1 days. */
    static int totalSilenceDays(int checkInIntervalDays) {
        return checkInIntervalDays + 3;
    }
}
