package kz.dlp.activation;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.security.RateLimiter;
import kz.dlp.shared.security.WebOrigins;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Primary;

/**
 * The baseline of the evaluation (verification plan, section 9.3), only in tests: a simple dead man's switch made from
 * the real engine. For the owners in {@link #OWNERS} the process ends at the moment when trusted persons would be
 * asked: k = 0 and a waiting period of 0. For the owners in {@link #WAITING_OWNERS}, the control, the real waiting
 * period starts at that moment instead: k = 0 and the waiting period of the proposed system, with its notices and the
 * owner's cancellation. Every other owner gets the real behaviour, so all designs run in one server with the same
 * check-ins, escalation, delivery guard, timers and clock.
 *
 * <p>An owner of the baseline or of the control has the same three trusted persons as the others only because arming
 * requires them. Nobody asks them and they have no part in the release. A cancellation in the control is the real one,
 * so it still tells them. The engine finds no confirmed shares, so it releases no capsule of its own; what the
 * recipients of a timer get is {@link BaselineEnvelope}.
 */
@Primary
class BaselineConfirmations extends Confirmations {

    /** The baseline owners. Static, so that they are known to a test server that starts again. */
    static final Set<UUID> OWNERS = ConcurrentHashMap.newKeySet();
    /** The owners of the control. */
    static final Set<UUID> WAITING_OWNERS = ConcurrentHashMap.newKeySet();

    private final ActivationStore store;
    private final Release release;
    private final BusinessClock business;

    BaselineConfirmations(ActivationStore store, ReleaseStore releases, Release release, Readiness readiness,
            TrustNetwork trust, ShareVault shares, CapsuleCatalog capsules, InvalidShares invalidShares,
            ConfirmationNotices notices, Outbox outbox, OwnerLock ownerLock, RateLimiter limiter,
            BusinessClock business, SecurityClock security) {
        super(store, releases, release, readiness, trust, shares, capsules, invalidShares, notices, outbox, ownerLock,
                limiter, business, security);
        this.store = store;
        this.release = release;
        this.business = business;
    }

    @Override
    void ask(UUID ownerId, @Nullable UUID reporter) {
        if (WAITING_OWNERS.contains(ownerId)) {
            release.startWaiting(store.find(ownerId));
            return;
        }
        if (!OWNERS.contains(ownerId)) {
            super.ask(ownerId, reporter);
            return;
        }
        Instant now = business.now();
        release.end(store.find(ownerId).withState("WAITING_PERIOD", null).waiting(now, false));
    }
}
