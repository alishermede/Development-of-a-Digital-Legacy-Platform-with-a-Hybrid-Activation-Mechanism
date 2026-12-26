package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import kz.dlp.notifications.Channel;
import kz.dlp.notifications.DeliveryListener;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.BusinessClock;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The messages of the activation as {@link kz.dlp.notifications.Outbox} sees them: which are still wanted, what a
 * delivery changes, and the line of each attempt in the owner's history.
 */
@Component
class ProcessDeliveries implements DeliveryListener {

    /** To the owner. */
    static final String CHECK_IN = "CHECK_IN";
    static final String WAITING_NOTICE = "WAITING_NOTICE";
    static final String CHECKS_STOPPED = "CHECKS_STOPPED";
    /** Only by email: no check-in channel works. */
    static final String CHECK_INS_FAILING = "CHECK_INS_FAILING";
    static final String CONFIRMATION_CHANGED = "CONFIRMATION_CHANGED";
    /** A trusted person reported the event, and the end of a report that nobody confirmed. */
    static final String EVENT_REPORTED = "EVENT_REPORTED";
    static final String REPORT_ENDED = "REPORT_ENDED";
    static final String SHARES_REPORTED = "SHARES_REPORTED";
    static final String PHONE_CODE = "PHONE_CODE";
    /** To trusted persons. */
    static final String CONFIRMATION_REQUEST = "CONFIRMATION_REQUEST";
    static final String CANCELLED = "CANCELLED";
    static final String SHARE_REQUEST = "SHARE_REQUEST";
    /** To recipients. */
    static final String CAPSULE_AVAILABLE = "CAPSULE_AVAILABLE";
    static final String SHARE_ARRIVED = "SHARE_ARRIVED";

    private static final Set<String> KINDS = Set.of(CHECK_IN, CHECK_INS_FAILING, WAITING_NOTICE, CHECKS_STOPPED, CONFIRMATION_CHANGED,
            EVENT_REPORTED, REPORT_ENDED, SHARES_REPORTED, PHONE_CODE, CONFIRMATION_REQUEST, CANCELLED, SHARE_REQUEST, CAPSULE_AVAILABLE,
            SHARE_ARRIVED);

    private final ActivationStore store;
    private final ReleaseStore releases;
    private final ActivationEngine engine;
    private final Release release;
    private final ConfirmationNotices confirmationNotices;
    private final InvalidShares invalidShares;
    private final BusinessClock business;

    ProcessDeliveries(ActivationStore store, ReleaseStore releases, ActivationEngine engine, Release release,
            ConfirmationNotices confirmationNotices, InvalidShares invalidShares, BusinessClock business) {
        this.store = store;
        this.releases = releases;
        this.engine = engine;
        this.release = release;
        this.confirmationNotices = confirmationNotices;
        this.invalidShares = invalidShares;
        this.business = business;
    }

    @Override
    public boolean handles(String kind) {
        return KINDS.contains(kind);
    }

    @Override
    public boolean wanted(Message message) {
        UUID ownerId = Objects.requireNonNull(message.ownerId());
        ActivationStore.Process process = store.find(ownerId);
        String state = process.state();
        // After an outage the late event is about to replace this message (section 13.4).
        boolean current = message.id().equals(process.messageId()) && !LateEvents.late(process.dueAt(), business);
        return switch (message.kind()) {
            case CHECK_IN -> current && ("ACTIVE".equals(state) || "CHECK_IN_PENDING".equals(state));
            case WAITING_NOTICE -> current && "WAITING_PERIOD".equals(state);
            case CHECK_INS_FAILING -> process.deliveryFault()
                    && ("ACTIVE".equals(state) || "CHECK_IN_PENDING".equals(state));
            case CHECKS_STOPPED -> "NOT_ARMED".equals(state);
            case CONFIRMATION_CHANGED -> confirmationNotices.wanted(message);
            case EVENT_REPORTED -> "AWAITING_CONFIRMATION".equals(state) && process.reported()
                    && process.activationId().equals(message.activationId());
            case REPORT_ENDED -> "ACTIVE".equals(state) || "CHECK_IN_PENDING".equals(state);
            case CONFIRMATION_REQUEST -> "AWAITING_CONFIRMATION".equals(state)
                    && process.activationId().equals(message.activationId())
                    && !releases.confirmed(ownerId, process.activationId(), message.personId());
            // Once they are asked again, "not needed any more" is not true.
            case CANCELLED -> !"AWAITING_CONFIRMATION".equals(state) && !"WAITING_PERIOD".equals(state)
                    && !"RELEASED".equals(state);
            case CAPSULE_AVAILABLE -> releases.notToldYet(message.subjectId()).contains(message.personId());
            case SHARE_REQUEST -> invalidShares.requestOpen(ownerId, message.personId());
            // Only after the release, which nothing undoes.
            case SHARES_REPORTED, SHARE_ARRIVED -> true;
            // PHONE_CODE has no attempt after the first.
            default -> false;
        };
    }

    /**
     * A check-in that no channel took waits for the next check-in time, so nothing is late for {@link LateEvents} when
     * the server starts again at night, or when a provider asked to wait for hours. A retry then would open the answer
     * window at that hour (section 13.4).
     */
    @Override
    public @Nullable Duration usefulFor(Message message) {
        return CHECK_IN.equals(message.kind()) ? LateEvents.TOLERANCE : null;
    }

    /** A retry of the waiting notice names the end that counts when a channel takes it. */
    @Override
    public @Nullable Fresh fresh(Message message) {
        return WAITING_NOTICE.equals(message.kind()) ? release.freshNotice(message) : null;
    }

    @Override
    public void accepted(Message message, Instant named) {
        release.noticeTaken(message, named);
    }

    @Override
    public void attempted(Message message, Channel channel, int attempt, boolean accepted) {
        store.auditAttempt(Objects.requireNonNull(message.ownerId()), business.now(),
                CHECK_IN.equals(message.kind()) ? "CHECK_IN_SENT" : "NOTICE_SENT", channel, attempt, accepted,
                message.personId(), CAPSULE_AVAILABLE.equals(message.kind()) ? message.subjectId() : null);
    }

    @Override
    public void failed(Message message) {
        if (CHECK_IN.equals(message.kind())) {
            engine.checkInFailed(message);
        } else if (CHECK_INS_FAILING.equals(message.kind())) {
            store.forgetFaultWarning(Objects.requireNonNull(message.ownerId()));
        }
    }

    @Override
    public void accepted(Message message) {
        switch (message.kind()) {
            case CHECK_IN -> engine.checkInTaken(message);
            case CONFIRMATION_CHANGED -> confirmationNotices.taken(message);
            case CONFIRMATION_REQUEST -> releases.requestDone(message.personId());
            case SHARE_REQUEST, SHARES_REPORTED -> invalidShares.taken(message.ownerId(), message.personId());
            case CAPSULE_AVAILABLE -> releases.told(message.subjectId(), message.personId(), business.now());
            default -> {
            }
        }
    }
}
