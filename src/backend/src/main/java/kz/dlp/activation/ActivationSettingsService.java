package kz.dlp.activation;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.UUID;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.trust.TrustNetwork;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner-level activation settings (FR-ACT-14): check-in interval, time and channels, k and the waiting period.
 * Until the activation process exists (DIP-43) every owner is in NOT_ARMED, so settings can always change.
 */
@Service
public class ActivationSettingsService {

    static final ActivationSettingsStore.Settings DEFAULTS =
            new ActivationSettingsStore.Settings(30, "10:00", "Asia/Almaty", false, true, 2, 7);

    private final ActivationSettingsStore store;
    private final TrustNetwork trust;
    private final OwnerLock ownerLock;
    private final SecurityClock clock;

    ActivationSettingsService(ActivationSettingsStore store, TrustNetwork trust, OwnerLock ownerLock,
            SecurityClock clock) {
        this.store = store;
        this.trust = trust;
        this.ownerLock = ownerLock;
        this.clock = clock;
    }

    /** The owner's k: saved, or the default of FR-ACT-04 (1 while the owner has one trusted person, otherwise 2). */
    public int k(UUID ownerId) {
        return settings(ownerId).k();
    }

    ActivationSettingsStore.Settings settings(UUID ownerId) {
        return store.find(ownerId).orElseGet(() -> {
            int k = trust.trustedPersonCount(ownerId) == 1 ? 1 : DEFAULTS.k();
            return new ActivationSettingsStore.Settings(DEFAULTS.checkInIntervalDays(), DEFAULTS.checkInTime(),
                    DEFAULTS.timeZone(), DEFAULTS.sms(), DEFAULTS.telegram(), k, DEFAULTS.waitingPeriodDays());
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
        store.save(ownerId, settings, clock.now());
    }

    /** Business days of silence before the process starts (FR-ACT-03): the interval, then reminders after 2 and 1 days. */
    static int totalSilenceDays(int checkInIntervalDays) {
        return checkInIntervalDays + 3;
    }
}
