package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import kz.dlp.notifications.Content;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.data.ActivationPhase;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import kz.dlp.shared.security.OwnerKeyCheck;
import kz.dlp.shared.security.WebOrigins;
import kz.dlp.trust.TrustChanged;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The activation process of one owner (section 7.5; contract, "Activation"): arming, check-ins and their escalation,
 * answers, AWAITING_CONFIRMATION, cancellation, and the return to NOT_ARMED when too few trusted persons who can
 * confirm remain ({@link Readiness#enoughTrustedPersons}). Two things lead to AWAITING_CONFIRMATION: an unanswered
 * final check-in, or the report of a trusted person ({@link #report}); from there the process is the same. Every transition, its timer and its history line are
 * written in one transaction under the owner lock (section 5.4b). Times are business times; tokens and transport use
 * the real clock.
 *
 * <p>A check-in step counts as sent only when a chosen channel confirmed transport (FR-NOT-13): otherwise the process
 * keeps its state, shows {@code deliveryFault}, and tries the same step again: first with the retries of
 * {@link Outbox}, then at the next check-in time. The answer window of a step starts at its first confirmed sending,
 * also when that is a retry ({@link #checkInTaken}). Time in which the server was down does not count
 * against the owner ({@link LateEvents}). The first attempt is made inside the transaction of the step; the
 * bot and the SMS emulator give up after 5 seconds.
 */
@Service
public class ActivationEngine {

    /** The callback data of the Telegram check-in button before the token. */
    public static final String CALLBACK_PREFIX = "ci:";

    /** FR-ACT-03: the answer window of the final check-in. */
    static final Duration FINAL_WINDOW = Duration.ofHours(1);
    /** The warning that no check-in reaches the owner is repeated at most this often while that lasts. */
    static final Duration FAULT_REMINDER = Duration.ofDays(7);

    /** The due event that ends a report without any confirmation (FR-ACT-17). */
    static final String REPORT_EXPIRED = "REPORT_EXPIRED";

    static final String NOT_READY = "NOT_READY";
    static final String NOT_ARMED = "NOT_ARMED";
    static final String CANCEL_REQUIRED = "CANCEL_REQUIRED";
    static final String NOTHING_TO_CANCEL = "NOTHING_TO_CANCEL";
    static final String CANNOT_CONFIRM = "CANNOT_CONFIRM";
    static final String REKEY_REQUIRED = "REKEY_REQUIRED";

    /** What the dashboard shows ({@code ActivationState}). */
    record View(String state, @Nullable String stage, UUID activationId, int k, int confirmations,
            @Nullable Instant lastAnswerAt, @Nullable Instant nextCheckInAt, @Nullable Instant waitingPeriodEndsAt,
            boolean deliveryFault, boolean rekeyRequired, List<Readiness.Issue> issues,
            @Nullable String startedBy) {
    }

    /** The check-in page ({@code CheckInPage}). */
    record Page(String ownerName, String stage, Instant expiresAt) {
    }

    /** The result of the Telegram check-in button. */
    public enum TelegramAnswer {
        ANSWERED,
        /** The check-in is over, or this is not the owner's Telegram account. */
        GONE
    }

    private final ActivationStore store;
    private final ActivationPhase phase;
    private final Confirmations confirmations;
    private final Release release;
    private final Readiness readiness;
    private final ActivationSettingsService settings;
    private final OwnerChannels channels;
    private final Outbox outbox;
    private final WebOrigins origins;
    private final OwnerLock ownerLock;
    private final OwnerKeyCheck keys;
    private final BusinessClock business;
    private final SecurityClock security;

    ActivationEngine(ActivationStore store, ActivationPhase phase, Confirmations confirmations, Release release,
            Readiness readiness, ActivationSettingsService settings, OwnerChannels channels,
            Outbox outbox, WebOrigins origins, OwnerLock ownerLock, OwnerKeyCheck keys, BusinessClock business,
            SecurityClock security) {
        this.store = store;
        this.phase = phase;
        this.confirmations = confirmations;
        this.release = release;
        this.readiness = readiness;
        this.settings = settings;
        this.channels = channels;
        this.outbox = outbox;
        this.origins = origins;
        this.ownerLock = ownerLock;
        this.keys = keys;
        this.business = business;
        this.security = security;
    }

    @Transactional
    View view(UUID ownerId) {
        return view(store.findOrCreate(ownerId, security.now()));
    }

    /** {@code POST /activation/arm}: from NOT_ARMED when ready; arming counts as an answer. */
    @Transactional
    View arm(UUID ownerId) {
        ownerLock.lock(ownerId);
        ActivationStore.Process process = store.find(ownerId);
        switch (process.state()) {
            case "ACTIVE" -> {
                return view(process);
            }
            case "CHECK_IN_PENDING", "AWAITING_CONFIRMATION", "WAITING_PERIOD" ->
                    throw ApiException.conflict(ProblemCodes.ACTIVATION_IN_PROGRESS, null);
            case "RELEASED" -> throw ApiException.conflict(ProblemCodes.RELEASED, null);
            default -> {
            }
        }
        List<Readiness.Issue> issues = readiness.issues(ownerId, rekeyRequired(process));
        if (!issues.isEmpty()) {
            throw notReady(issues);
        }
        Instant now = business.now();
        ActivationStore.Process armed = process.answered(now).withRekey(false)
                .withDue("SEND_SCHEDULED", scheduledAfter(ownerId, now));
        store.save(armed, security.now());
        outbox.drop(ownerId, ProcessDeliveries.CHECKS_STOPPED);
        store.audit(ownerId, now, "STATE_CHANGED", "NOT_ARMED", "ACTIVE", null, null);
        return view(armed);
    }

    /** {@code POST /activation/check-in}: "I'm OK" from the dashboard. */
    @Transactional
    View checkIn(UUID ownerId) {
        ownerLock.lock(ownerId);
        ActivationStore.Process process = store.find(ownerId);
        switch (process.state()) {
            case "ACTIVE", "CHECK_IN_PENDING" -> {
            }
            case "NOT_ARMED" -> throw ApiException.conflict(NOT_ARMED, null);
            case "RELEASED" -> throw ApiException.conflict(ProblemCodes.RELEASED, null);
            default -> throw ApiException.conflict(CANCEL_REQUIRED, null);
        }
        return view(answer(process, "WEB"));
    }

    /** {@code GET /checkins/{token}}: opening the page changes nothing (FR-ACT-16). */
    @Transactional(readOnly = true)
    Page checkInPage(String token) {
        // Without a next event the last window is over, and the process waits for an answer before new capsule keys.
        ActivationStore.Process process = byToken(token).filter(found -> found.dueAt() != null)
                .orElseThrow(ApiException::gone);
        ActivationStore.Owner owner = store.owner(process.ownerId());
        String stage = unconfirmed(process, Tokens.hash(token))
                ? Objects.requireNonNull(process.dueEvent()).substring("SEND_".length()) : String.valueOf(process.stage());
        return new Page(owner.name() == null ? "" : owner.name(), stage,
                Objects.requireNonNull(process.dueAt()));
    }

    /** {@code POST /checkins/{token}/answer}: the "I'm OK" button of the SMS link; the next check-in time. */
    @Transactional
    Instant answerByLink(String token) {
        ActivationStore.Process found = byToken(token).orElseThrow(ApiException::gone);
        ownerLock.lock(found.ownerId());
        ActivationStore.Process process = byToken(token).orElseThrow(ApiException::gone);
        return Objects.requireNonNull(answer(process, "SMS").dueAt());
    }

    /** The Telegram check-in button: counts only when the owner's linked account presses it. */
    @Transactional
    public TelegramAnswer answerByTelegram(String token, long telegramUserId) {
        ActivationStore.Process found = byToken(token).orElse(null);
        if (found == null || !Long.valueOf(telegramUserId).equals(channels.telegramUser(found.ownerId()))) {
            return TelegramAnswer.GONE;
        }
        ownerLock.lock(found.ownerId());
        ActivationStore.Process process = byToken(token).orElse(null);
        if (process == null) {
            return TelegramAnswer.GONE;
        }
        answer(process, "TELEGRAM");
        return TelegramAnswer.ANSWERED;
    }

    /**
     * {@code POST /mini/owners/{ownerId}/report-event}: a trusted person knows that something happened to the owner
     * (FR-ACT-17). Missed check-ins are not needed: the owner is warned on every channel, the other trusted persons are
     * asked, and enough confirmations start the waiting period. The report itself is no confirmation. It is accepted
     * only from a person whose confirmation would count.
     */
    @Transactional
    public void report(UUID ownerId, long telegramUserId) {
        TrustNetwork.Contact reporter = confirmations.reporter(ownerId, telegramUserId);
        ActivationStore.Process process = store.find(ownerId);
        switch (process.state()) {
            case "ACTIVE", "CHECK_IN_PENDING" -> {
            }
            case "AWAITING_CONFIRMATION" -> {
                // The trusted persons were asked already; this person can confirm.
                return;
            }
            case "WAITING_PERIOD" -> throw ApiException.conflict(Confirmations.WAITING_PERIOD, null);
            case "RELEASED" -> throw ApiException.conflict(ProblemCodes.RELEASED, null);
            default -> throw ApiException.conflict(NOT_ARMED, null);
        }
        if (rekeyRequired(process)) {
            // As after unanswered check-ins: no new activation with the capsule keys of a cancelled one (FR-CRY-18).
            throw ApiException.conflict(REKEY_REQUIRED, null);
        }
        if (!readiness.canConfirm(ownerId, reporter.personId())) {
            throw ApiException.conflict(CANNOT_CONFIRM, null);
        }
        Instant now = business.now();
        store.save(process.withState("AWAITING_CONFIRMATION", null).withStart(ActivationStore.REPORT).withToken(null)
                .withMessage(null, null).withFault(false)
                .withDue(REPORT_EXPIRED, now.plus(confirmations.reportWindow())), security.now());
        outbox.drop(ownerId, ProcessDeliveries.CHECK_IN, ProcessDeliveries.CHECK_INS_FAILING,
                ProcessDeliveries.CANCELLED, ProcessDeliveries.REPORT_ENDED);
        store.auditAbout(ownerId, now, "REPORTED", null, null, reporter.personId(), null);
        store.audit(ownerId, now, "STATE_CHANGED", process.state(), "AWAITING_CONFIRMATION", null, null);
        ConfirmationTexts texts = ConfirmationTexts.of(store.owner(ownerId).language());
        outbox.enqueue(Message.toOwner(ProcessDeliveries.EVENT_REPORTED, ownerId)
                .about(process.activationId(), null, null), release.ownerContents(ownerId,
                        texts.reported(readiness.confirmationsNeeded(ownerId), release.cabinet())));
        confirmations.ask(ownerId, reporter.personId());
    }

    /**
     * {@code POST /activation/cancel}: only after trusted persons were asked. CANCELLED is recorded and the process
     * returns to ACTIVE with a new activation ID and {@code rekeyRequired} (FR-ACT-10, FR-CRY-18).
     */
    @Transactional
    View cancel(UUID ownerId, byte[] authKey) {
        keys.check(ownerId, authKey);
        ownerLock.lock(ownerId);
        ActivationStore.Process process = store.find(ownerId);
        switch (process.state()) {
            case "AWAITING_CONFIRMATION", "WAITING_PERIOD" -> {
            }
            case "RELEASED" -> throw ApiException.conflict(ProblemCodes.RELEASED, null);
            default -> throw ApiException.conflict(NOTHING_TO_CANCEL, null);
        }
        Instant now = business.now();
        confirmations.cancelled(ownerId, process.activationId());
        ActivationStore.Process cancelled = process.cancelled(now)
                .withDue("SEND_SCHEDULED", scheduledAfter(ownerId, now));
        store.save(cancelled, security.now());
        outbox.drop(ownerId, ProcessDeliveries.WAITING_NOTICE, ProcessDeliveries.CONFIRMATION_CHANGED);
        store.audit(ownerId, now, "STATE_CHANGED", process.state(), "CANCELLED", "WEB", null);
        store.audit(ownerId, now, "CANCELLED", null, null, "WEB", null);
        store.audit(ownerId, now, "STATE_CHANGED", "CANCELLED", "ACTIVE", null, null);
        return view(cancelled);
    }

    @Transactional(readOnly = true)
    List<ActivationStore.Audit> history(UUID ownerId, @Nullable Instant before, int limit) {
        return store.history(ownerId, before, limit);
    }

    /**
     * One due event, inside the transaction of {@link DueEvents}, which holds the lock of due events. An event that
     * changed meanwhile is skipped.
     */
    void process(ActivationStore.Due due) {
        ownerLock.lock(due.ownerId());
        if ("CAPSULE_AVAILABLE".equals(due.event())) {
            release.available(due.ownerId(), Objects.requireNonNull(due.subjectId()));
            return;
        }
        if (ActivationStore.ASK_AGAIN.equals(due.event())) {
            confirmations.askAgain(due.ownerId(), Objects.requireNonNull(due.subjectId()));
            return;
        }
        ActivationStore.Process process = store.find(due.ownerId());
        if (!due.event().equals(process.dueEvent()) || process.dueAt() == null
                || process.dueAt().isAfter(business.now())) {
            return;
        }
        switch (due.event()) {
            case "SEND_SCHEDULED" -> {
                if (readiness.enoughTrustedPersons(process.ownerId())) {
                    send(process, "SCHEDULED");
                } else {
                    stop(process);
                }
            }
            case "SEND_REPEATED" -> send(process, "REPEATED");
            case "SEND_FINAL" -> {
                if (LateEvents.late(process.dueAt(), business)) {
                    finalAtNextCheckInTime(process);
                } else {
                    send(process, "FINAL");
                }
            }
            case "FINAL_EXPIRED" -> {
                if (rekeyRequired(process)) {
                    // After a cancellation the old shares may be open: no new activation before new capsule keys
                    // (contract, cancelActivation). Only an answer ends this wait: new keys are refused until then.
                    store.save(process.withDue(null, null), security.now());
                } else if (LateEvents.late(process.dueAt(), business)) {
                    // The server was down in the final window, so the owner could not answer.
                    finalAtNextCheckInTime(process);
                } else {
                    awaitConfirmation(process);
                }
            }
            case REPORT_EXPIRED -> reportExpired(process);
            case "WAITING_NOTICE" -> release.notice(process);
            case "WAITING_END" -> release.end(process);
            default -> throw new IllegalStateException("Unknown due event " + due.event());
        }
    }

    /** After a change of the trusted persons or k: ACTIVE needs enough trusted persons who can confirm. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trustChanged(TrustChanged event) {
        ownerLock.lock(event.ownerId());
        ActivationStore.Process process = store.find(event.ownerId());
        if ("ACTIVE".equals(process.state()) && !readiness.enoughTrustedPersons(event.ownerId())) {
            stop(process);
        }
    }

    private ActivationStore.Process answer(ActivationStore.Process process, String channel) {
        Instant now = business.now();
        ActivationStore.Process answered = process.answered(now)
                .withDue("SEND_SCHEDULED", scheduledAfter(process.ownerId(), now));
        store.save(answered, security.now());
        outbox.drop(process.ownerId(), ProcessDeliveries.CHECK_IN, ProcessDeliveries.CHECK_INS_FAILING);
        store.audit(process.ownerId(), now, "CHECK_IN_ANSWERED", null, null, channel, null);
        if (!"ACTIVE".equals(process.state())) {
            store.audit(process.ownerId(), now, "STATE_CHANGED", process.state(), "ACTIVE", null, null);
        }
        return answered;
    }

    private void send(ActivationStore.Process process, String stage) {
        UUID ownerId = process.ownerId();
        Instant now = business.now();
        ActivationSettingsStore.Settings saved = settings.settings(ownerId);
        ActivationTexts texts = ActivationTexts.of(store.owner(ownerId).language());
        Tokens.Issued token = Tokens.issue();
        Message message = Message.toOwner(ProcessDeliveries.CHECK_IN, ownerId)
                .about(process.activationId(), stage, null);
        List<Content> contents = new ArrayList<>();
        if (saved.telegram()) {
            contents.add(Content.telegramButton(texts.checkIn(stage), texts.button, CALLBACK_PREFIX + token.value()));
        }
        if (saved.sms()) {
            contents.add(Content.sms(
                    texts.checkIn(stage) + texts.smsLink.formatted(origins.primary() + "/checkin#" + token.value())));
        }
        Outbox.Sent sent = outbox.sendNow(message, contents);
        sent.attempts().forEach(attempt -> store.auditAttempt(ownerId, now, "CHECK_IN_SENT", attempt.channel(), 1,
                attempt.accepted(), null, null));
        if (!sent.accepted()) {
            store.save(process.withMessage(message.id(), sent.retrying() ? token.hash() : null).withFault(true)
                    .withDue(process.dueEvent(), retryAt(ownerId, now)), security.now());
            // The round is over when every channel refused for good. A second failed round does not wait for its retries:
            // those of the first one may have been cut short by a stop of the server or by the speed of the demo.
            if (!sent.retrying() || process.deliveryFault()) {
                warnOfFault(ownerId, saved, now);
            }
            return;
        }
        checkInSent(process, message.id(), stage, token.hash(), now);
    }

    /**
     * A retry of a check-in was accepted. If it is the first channel that took the current step, the step counts as sent
     * from now, with the full answer window (FR-NOT-13, NR-06). Runs under the owner lock.
     */
    void checkInTaken(Message message) {
        ActivationStore.Process process = store.find(Objects.requireNonNull(message.ownerId()));
        String stage = Objects.requireNonNull(message.version());
        if (message.id().equals(process.messageId()) && process.pendingTokenHash() != null
                && ("SEND_" + stage).equals(process.dueEvent())) {
            checkInSent(process, message.id(), stage, process.pendingTokenHash(), business.now());
        }
    }

    /** A channel gave up the current check-in. When no channel is left, the owner gets an email. Under the owner lock. */
    void checkInFailed(Message message) {
        UUID ownerId = Objects.requireNonNull(message.ownerId());
        ActivationStore.Process process = store.find(ownerId);
        if (message.id().equals(process.messageId()) && process.deliveryFault() && outbox.over(message.id())) {
            warnOfFault(ownerId, settings.settings(ownerId), business.now());
        }
    }

    // Email is no check-in channel: this message has no token, and its transport confirms nothing (FR-NOT-13).
    private void warnOfFault(UUID ownerId, ActivationSettingsStore.Settings saved, Instant now) {
        if (!store.takeFaultWarning(ownerId, now, FAULT_REMINDER)) {
            return;
        }
        ActivationTexts texts = ActivationTexts.of(store.owner(ownerId).language());
        List<String> failed = new ArrayList<>();
        if (saved.telegram()) {
            failed.add("Telegram");
        }
        if (saved.sms()) {
            failed.add("SMS");
        }
        outbox.enqueue(Message.toOwner(ProcessDeliveries.CHECK_INS_FAILING, ownerId),
                List.of(Content.email(texts.unreachableSubject,
                        texts.unreachable.formatted(String.join(", ", failed), origins.primary() + "/"))));
    }

    private void checkInSent(ActivationStore.Process process, UUID messageId, String stage, byte[] tokenHash,
            Instant now) {
        UUID ownerId = process.ownerId();
        ActivationStore.Process sent = process.withState("CHECK_IN_PENDING", stage).withToken(tokenHash)
                .withMessage(messageId, null).withFault(false);
        sent = switch (stage) {
            case "SCHEDULED" -> sent.withDue("SEND_REPEATED", nextStep(ownerId, now, 2));
            case "REPEATED" -> sent.withDue("SEND_FINAL", nextStep(ownerId, now, 1));
            default -> sent.withDue("FINAL_EXPIRED", now.plus(atLeastMinimum(FINAL_WINDOW)));
        };
        store.save(sent, security.now());
        outbox.drop(ownerId, ProcessDeliveries.CHECK_INS_FAILING);
        if (!"CHECK_IN_PENDING".equals(process.state())) {
            store.audit(ownerId, now, "STATE_CHANGED", process.state(), "CHECK_IN_PENDING", null, null);
        }
    }

    // The final check-in goes out at the next check-in time, not at once, which could be at night (FR-NOT-09). The
    // tokens stay, so until then the button and the link that the owner already has still answer. The old message gets
    // no more retries, and the result of one that is under way starts no window (section 13.4).
    private void finalAtNextCheckInTime(ActivationStore.Process process) {
        store.save(process.withMessage(null, process.pendingTokenHash())
                .withDue("SEND_FINAL", retryAt(process.ownerId(), business.now())), security.now());
        outbox.drop(process.ownerId(), ProcessDeliveries.CHECK_IN);
    }

    // The final check-in went unanswered: every trusted person is asked to confirm (FR-ACT-07, FR-NOT-04).
    private void awaitConfirmation(ActivationStore.Process process) {
        Instant now = business.now();
        store.save(process.withState("AWAITING_CONFIRMATION", null).withStart(ActivationStore.SILENCE).withToken(null)
                .withMessage(null, null).withDue(null, null), security.now());
        outbox.drop(process.ownerId(), ProcessDeliveries.CHECK_IN, ProcessDeliveries.CANCELLED,
                ProcessDeliveries.REPORT_ENDED);
        store.audit(process.ownerId(), now, "STATE_CHANGED", process.state(), "AWAITING_CONFIRMATION", null, null);
        confirmations.ask(process.ownerId(), null);
    }

    // Nobody confirmed the report in time: the check-ins go on where they were. The last answer stays, so a report
    // cannot move the next check-in further away; one that is overdue goes out at the next check-in time.
    private void reportExpired(ActivationStore.Process process) {
        UUID ownerId = process.ownerId();
        Instant now = business.now();
        if (confirmations.any(process)) {
            store.save(process.withDue(null, null), security.now());
            return;
        }
        if (LateEvents.late(process.dueAt(), business)) {
            // The server was down, so the trusted persons could not confirm.
            store.save(process.withDue(REPORT_EXPIRED, now.plus(confirmations.reportWindow())), security.now());
            return;
        }
        confirmations.reportEnded(ownerId);
        outbox.drop(ownerId, ProcessDeliveries.EVENT_REPORTED);
        Instant scheduled = scheduledAfter(ownerId, process.lastAnswerAt() == null ? now : process.lastAnswerAt());
        ActivationStore.Process active = process.withState("ACTIVE", null).withStart(null)
                .withDue("SEND_SCHEDULED", scheduled.isAfter(now) ? scheduled : retryAt(ownerId, now));
        store.save(active, security.now());
        store.audit(ownerId, now, "STATE_CHANGED", process.state(), "ACTIVE", null, null);
        if (!readiness.enoughTrustedPersons(ownerId)) {
            stop(active);
            return;
        }
        ConfirmationTexts texts = ConfirmationTexts.of(store.owner(ownerId).language());
        outbox.enqueue(Message.toOwner(ProcessDeliveries.REPORT_ENDED, ownerId)
                .about(process.activationId(), null, null),
                release.ownerContents(ownerId, texts.reportEnded(release.cabinet())));
    }

    // Too few trusted persons who can confirm: the process stops, and the owner is told on every channel.
    private void stop(ActivationStore.Process process) {
        UUID ownerId = process.ownerId();
        Instant now = business.now();
        store.save(process.withState("NOT_ARMED", null).withToken(null).withMessage(null, null).withFault(false)
                .withDue(null, null), security.now());
        outbox.drop(ownerId, ProcessDeliveries.CHECK_IN, ProcessDeliveries.CHECK_INS_FAILING);
        store.audit(ownerId, now, "STATE_CHANGED", process.state(), "NOT_ARMED", null, null);
        ActivationStore.Owner owner = store.owner(ownerId);
        ActivationTexts texts = ActivationTexts.of(owner.language());
        String text = texts.stopped.formatted(origins.primary() + "/");
        List<Content> contents = new ArrayList<>();
        contents.add(Content.email(texts.stoppedSubject, text));
        if (channels.telegramUser(ownerId) != null) {
            contents.add(Content.telegram(texts.stoppedSubject + "\n\n" + text));
        }
        outbox.enqueue(Message.toOwner(ProcessDeliveries.CHECKS_STOPPED, ownerId)
                .about(process.activationId(), null, null), contents);
    }

    // The token of a step that no channel confirmed: the message may have arrived all the same (section 13.4).
    private static boolean unconfirmed(ActivationStore.Process process, byte @Nullable [] tokenHash) {
        return process.pendingTokenHash() != null && Arrays.equals(process.pendingTokenHash(), tokenHash);
    }

    private Optional<ActivationStore.Process> byToken(String token) {
        byte[] hash = Tokens.hash(token);
        if (hash == null) {
            return Optional.empty();
        }
        return store.findByToken(hash).filter(process -> "CHECK_IN_PENDING".equals(process.state())
                || ("ACTIVE".equals(process.state()) && unconfirmed(process, hash)));
    }

    private View view(ActivationStore.Process process) {
        UUID ownerId = process.ownerId();
        boolean checkInDue = process.dueEvent() != null && process.dueEvent().startsWith("SEND_");
        boolean asked = "AWAITING_CONFIRMATION".equals(process.state()) || "WAITING_PERIOD".equals(process.state());
        boolean rekey = rekeyRequired(process);
        return new View(process.state(), process.stage(), process.activationId(),
                readiness.confirmationsNeeded(ownerId), asked ? confirmations.count(process) : 0, process.lastAnswerAt(),
                checkInDue ? process.dueAt() : null,
                "WAITING_PERIOD".equals(process.state()) ? process.waitingEndsAt() : null, process.deliveryFault(),
                rekey, readiness.issues(ownerId, rekey), asked ? process.startedBy() : null);
    }

    // After a cancellation, until every capsule has a newer key version than it had then (FR-CRY-18).
    private boolean rekeyRequired(ActivationStore.Process process) {
        return process.rekeyRequired() && phase.rekeyPending(process.ownerId());
    }

    // The scheduled check-in: checkInIntervalDays after the answer, at checkInTime in the owner's time zone.
    private Instant scheduledAfter(UUID ownerId, Instant answeredAt) {
        return stepAfter(ownerId, answeredAt, settings.settings(ownerId).checkInIntervalDays());
    }

    // The repeated or final check-in: that many days after the date of the last one, but not earlier than that many
    // calendar days after its sending, less the tolerance. A check-in sent late in the day would otherwise get a
    // shorter answer window; the next step then moves to the next day. Calendar days, because the day of a change to
    // summer time has 23 hours. Only a check-in time inside the skipped hour still moves a day then (section 13.3).
    private Instant nextStep(UUID ownerId, Instant sentAt, int days) {
        Instant due = stepAfter(ownerId, sentAt, days);
        ZoneId zone = ZoneId.of(settings.settings(ownerId).timeZone());
        Instant earliest = sentAt.atZone(zone).plusDays(days).toInstant().minus(LateEvents.tolerance(business));
        return due.isBefore(earliest) ? stepAfter(ownerId, sentAt, days + 1) : due;
    }

    // That many days after a date, at the check-in time in the owner's time zone (FR-NOT-09).
    private Instant stepAfter(UUID ownerId, Instant from, int days) {
        ActivationSettingsStore.Settings saved = settings.settings(ownerId);
        ZoneId zone = ZoneId.of(saved.timeZone());
        LocalDate date = from.atZone(zone).toLocalDate().plusDays(days);
        Instant due = date.atTime(LocalTime.parse(saved.checkInTime())).atZone(zone).toInstant();
        Instant earliest = from.plus(business.minimumWindow());
        return due.isBefore(earliest) ? earliest : due;
    }

    // A step that could not be sent is tried again at the next check-in time (FR-NOT-13).
    private Instant retryAt(UUID ownerId, Instant now) {
        ActivationSettingsStore.Settings saved = settings.settings(ownerId);
        ZoneId zone = ZoneId.of(saved.timeZone());
        Instant today = now.atZone(zone).toLocalDate().atTime(LocalTime.parse(saved.checkInTime())).atZone(zone)
                .toInstant();
        return today.isAfter(now) ? today : today.atZone(zone).plusDays(1).toInstant();
    }

    private Duration atLeastMinimum(Duration window) {
        Duration minimum = business.minimumWindow();
        return window.compareTo(minimum) >= 0 ? window : minimum;
    }

    private static ApiException notReady(List<Readiness.Issue> issues) {
        ApiException refused = ApiException.conflict(NOT_READY, null);
        refused.getBody().setProperty("readinessIssues", issues.stream().map(ActivationEngine::issue).toList());
        return refused;
    }

    static Map<String, Object> issue(Readiness.Issue issue) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("code", issue.code());
        if (issue.capsuleId() != null) {
            json.put("capsuleId", issue.capsuleId());
        }
        if (issue.personId() != null) {
            json.put("personId", issue.personId());
        }
        if (issue.channel() != null) {
            json.put("channel", issue.channel());
        }
        return json;
    }
}
