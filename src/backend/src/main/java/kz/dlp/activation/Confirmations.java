package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Confirmation;
import kz.dlp.shared.crypto.Signatures;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.RateLimiter;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The trusted persons' side of AWAITING_CONFIRMATION, whatever started it (contract, "Activation" and {@code Confirmation}; FR-ACT-08,
 * FR-ACT-12, FR-CRY-06, FR-CRY-16, FR-NOT-04). A confirmation is accepted only if it is signed with the person's
 * current key in the format {@code dl/v2/confirmation}, its {@code issuedAt} is within 10 minutes of the real clock,
 * and its items are exactly the pairs of the current task. It counts only if the person can confirm every capsule at
 * that moment ({@link Readiness#canConfirm}); otherwise its shares are stored, but it does not bring the waiting
 * period closer. The waiting period starts when enough confirmations count ({@link Readiness#confirmationsNeeded}).
 * After the release the same operations answer the requests for new shares ({@link InvalidShares}).
 */
@Service
public class Confirmations {

    /** FR-CRY-16: how far {@code issuedAt} may be from the real clock. */
    static final Duration ISSUED_AT_TOLERANCE = Duration.ofMinutes(10);
    /** A trusted person whom no channel reached is asked again this long after the last request, in business time. */
    static final Duration REQUEST_INTERVAL = Duration.ofHours(24);
    /** Each report writes to the owner and to every other trusted person, so there are few of them. */
    static final RateLimiter.Limit REPORTS = new RateLimiter.Limit("event-reports", 5, Duration.ofHours(1));
    static final RateLimiter.Limit SUBMISSIONS = new RateLimiter.Limit("confirmations", 20, Duration.ofHours(1));

    /** FR-ACT-17: a report without any confirmation ends after this time. */
    static final Duration REPORT_WINDOW = Duration.ofHours(24);

    static final String NOT_AWAITING_CONFIRMATION = "NOT_AWAITING_CONFIRMATION";
    static final String STALE_ACTIVATION = "STALE_ACTIVATION";
    static final String KEY_LOST = "KEY_LOST";
    static final String WAITING_PERIOD = "WAITING_PERIOD";
    static final String SIGNATURE_INVALID = "SIGNATURE_INVALID";
    static final String ITEMS_MISMATCH = "ITEMS_MISMATCH";
    static final String ISSUED_AT_OUT_OF_RANGE = "ISSUED_AT_OUT_OF_RANGE";

    /** {@code ConfirmationTask}; after the release it asks for new shares (FR-CRY-15). */
    public record Task(UUID ownerId, UUID activationId, UUID trustedPersonId, List<TaskCapsule> capsules,
            List<Blocked> blocked, boolean afterRelease) {
    }

    public record TaskCapsule(UUID capsuleId, int keyVersion, byte[] sealedShare, List<TaskRecipient> recipients) {
    }

    public record TaskRecipient(UUID recipientId, byte[] publicKey) {
    }

    public record Blocked(UUID capsuleId, UUID recipientId) {
    }

    /** One item of a submitted {@code Confirmation}, in the order sent. */
    public record Item(UUID capsuleId, int keyVersion, UUID recipientId, byte[] sealedShare) {
    }

    private final ActivationStore store;
    private final ReleaseStore releases;
    private final Release release;
    private final Readiness readiness;
    private final TrustNetwork trust;
    private final ShareVault shares;
    private final CapsuleCatalog capsules;
    private final InvalidShares invalidShares;
    private final ConfirmationNotices notices;
    private final Outbox outbox;
    private final OwnerLock ownerLock;
    private final RateLimiter limiter;
    private final BusinessClock business;
    private final SecurityClock security;

    Confirmations(ActivationStore store, ReleaseStore releases, Release release, Readiness readiness,
            TrustNetwork trust, ShareVault shares, CapsuleCatalog capsules,
            InvalidShares invalidShares, ConfirmationNotices notices, Outbox outbox, OwnerLock ownerLock,
            RateLimiter limiter, BusinessClock business, SecurityClock security) {
        this.store = store;
        this.releases = releases;
        this.release = release;
        this.readiness = readiness;
        this.trust = trust;
        this.shares = shares;
        this.capsules = capsules;
        this.invalidShares = invalidShares;
        this.notices = notices;
        this.outbox = outbox;
        this.ownerLock = ownerLock;
        this.limiter = limiter;
        this.business = business;
        this.security = security;
    }

    /**
     * The process reached AWAITING_CONFIRMATION: every trusted person who accepted is asked (FR-NOT-04), except the one
     * whose report started it, who is in the Mini App already.
     */
    void ask(UUID ownerId, @Nullable UUID reporter) {
        ActivationStore.Process process = store.find(ownerId);
        trust.contacts(ownerId).stream().filter(TrustNetwork.Contact::trustedPerson)
                .filter(contact -> !contact.personId().equals(reporter)).forEach(contact -> ask(contact, process));
    }

    /**
     * The trusted person who reports the event (FR-ACT-17), with the owner lock taken. 404 for everybody else, 409 for a
     * lost key.
     */
    TrustNetwork.Contact reporter(UUID ownerId, long telegramUserId) {
        limiter.acquire(REPORTS, Long.toString(telegramUserId));
        lockOwner(ownerId);
        TrustNetwork.Contact me = trustedContact(ownerId, telegramUserId);
        if ("LOST".equals(me.keyStatus())) {
            throw ApiException.conflict(KEY_LOST, null);
        }
        return me;
    }

    /** Whether anybody confirmed the current episode, also when the confirmation does not count. */
    boolean any(ActivationStore.Process process) {
        return releases.anyConfirmation(process.ownerId(), process.activationId());
    }

    /** A report ended without a confirmation: nobody is asked any more. */
    void reportEnded(UUID ownerId) {
        outbox.drop(ownerId, ProcessDeliveries.CONFIRMATION_REQUEST, ProcessDeliveries.CONFIRMATION_CHANGED);
        releases.requestsDone(ownerId);
    }

    /**
     * The request to this person reached nobody for a day: they are asked again, under the owner lock, without any
     * change of the process. A person who was reached, who confirmed, or whose episode is over is not asked.
     */
    void askAgain(UUID ownerId, UUID personId) {
        ReleaseStore.UnansweredRequest last = releases.requestNotTaken(personId).orElse(null);
        Instant now = business.now();
        if (last == null || last.againAt().isAfter(now)) {
            return;
        }
        ActivationStore.Process process = store.find(ownerId);
        TrustNetwork.Contact contact = trust.contacts(ownerId).stream()
                .filter(person -> person.personId().equals(personId) && person.trustedPerson()).findFirst()
                .orElse(null);
        if (contact == null || !"AWAITING_CONFIRMATION".equals(process.state())
                || !process.activationId().equals(last.activationId())
                || releases.confirmed(ownerId, process.activationId(), personId)) {
            releases.requestDone(personId);
        } else if (!outbox.over(last.messageId())) {
            // A retry is still open, for example because Telegram asked to wait: no second copy beside it.
            releases.requestNotTaken(ownerId, last.activationId(), personId, last.messageId(),
                    now.plus(REQUEST_INTERVAL));
        } else {
            ask(contact, process);
        }
    }

    private void ask(TrustNetwork.Contact contact, ActivationStore.Process process) {
        UUID ownerId = contact.ownerId();
        UUID activationId = process.activationId();
        Instant now = business.now();
        String ownerName = store.owner(ownerId).name();
        Message message = Message.toPerson(ProcessDeliveries.CONFIRMATION_REQUEST, ownerId, contact.personId())
                .about(activationId, null, null);
        ReleaseTexts texts = ReleaseTexts.of(String.valueOf(contact.language()));
        String text = (process.reported() ? texts.askReported : texts.askTrusted)
                .formatted(ownerName == null ? "" : ownerName);
        if (release.tell(contact, message, text, null, now)) {
            releases.requestDone(contact.personId());
        } else {
            // Also while retries follow: if one of them is accepted, ProcessDeliveries removes this again.
            releases.requestNotTaken(ownerId, activationId, contact.personId(), message.id(),
                    now.plus(REQUEST_INTERVAL));
        }
    }

    /** A cancellation: the confirmations of the episode are deleted and the trusted persons told (FR-ACT-10). */
    void cancelled(UUID ownerId, UUID activationId) {
        outbox.drop(ownerId, ProcessDeliveries.CONFIRMATION_REQUEST);
        releases.requestsDone(ownerId);
        releases.deleteConfirmations(ownerId, activationId);
        releases.saveRekeyBaseline(ownerId);
        Instant now = business.now();
        String ownerName = store.owner(ownerId).name();
        for (TrustNetwork.Contact contact : trust.contacts(ownerId)) {
            if (contact.trustedPerson()) {
                ReleaseTexts texts = ReleaseTexts.of(String.valueOf(contact.language()));
                Message message = Message.toPerson(ProcessDeliveries.CANCELLED, ownerId, contact.personId())
                        .about(activationId, null, null);
                release.tell(contact, message, texts.cancelled.formatted(ownerName == null ? "" : ownerName), null,
                        now);
            }
        }
    }

    /** {@code GET /mini/confirmations/{ownerId}}. */
    @Transactional(readOnly = true)
    public Task task(UUID ownerId, long telegramUserId) {
        TrustNetwork.Contact me = trustedContact(ownerId, telegramUserId);
        return currentTask(store.find(ownerId), me);
    }

    /** {@code POST /mini/confirmations/{ownerId}}. */
    @Transactional
    public void submit(UUID ownerId, long telegramUserId, String activationId, String issuedAt, List<Item> items,
            byte[] signature) {
        limiter.acquire(SUBMISSIONS, Long.toString(telegramUserId));
        lockOwner(ownerId);
        TrustNetwork.Contact me = trustedContact(ownerId, telegramUserId);
        ActivationStore.Process process = store.find(ownerId);
        Task task = currentTask(process, me);
        if (!process.activationId().toString().equals(activationId)) {
            throw ApiException.conflict(STALE_ACTIVATION, null);
        }
        requireExactItems(task, items);
        requireRecent(issuedAt);
        Confirmation signed = new Confirmation(ownerId.toString(), me.personId().toString(), activationId, issuedAt,
                items.stream().map(item -> new Confirmation.Item(item.capsuleId().toString(), item.keyVersion(),
                        item.recipientId().toString(), item.sealedShare())).toList());
        if (me.currentKey() == null || !Signatures.verifyConfirmation(me.currentKey(), signed, signature)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, SIGNATURE_INVALID, null);
        }
        List<ReleaseStore.Item> sealed = items.stream().map(item -> new ReleaseStore.Item(item.capsuleId(),
                item.keyVersion(), item.recipientId(), item.sealedShare())).toList();
        if (task.afterRelease()) {
            invalidShares.answered(ownerId, process.activationId(), me.personId(), issuedAt, signature, sealed);
            return;
        }
        boolean counted = readiness.canConfirm(ownerId, me.personId());
        Instant now = business.now();
        releases.confirm(ownerId, process.activationId(), me.personId(), issuedAt, signature, sealed, counted, now);
        store.auditAbout(ownerId, now, "CONFIRMED", null, null, me.personId(), null);
        if (releases.count(ownerId, process.activationId()) >= readiness.confirmationsNeeded(ownerId)) {
            // Its notice says that enough persons confirmed, so this confirmation gets no message of its own.
            release.startWaiting(process);
        } else {
            notices.changed(ownerId, me.personId());
        }
    }

    /**
     * {@code DELETE /mini/confirmations/{ownerId}?activationId=}: only before the waiting period (FR-ACT-12). After
     * the release the recipients open the capsules with the shares of the confirmations, so they must stay.
     */
    @Transactional
    public void withdraw(UUID ownerId, long telegramUserId, UUID activationId) {
        lockOwner(ownerId);
        TrustNetwork.Contact me = trustedContact(ownerId, telegramUserId);
        ActivationStore.Process process = store.find(ownerId);
        if (!process.activationId().equals(activationId)) {
            throw ApiException.conflict(STALE_ACTIVATION, null);
        }
        if ("WAITING_PERIOD".equals(process.state()) || "RELEASED".equals(process.state())) {
            throw ApiException.conflict(WAITING_PERIOD, null);
        }
        if (!"AWAITING_CONFIRMATION".equals(process.state())) {
            // Nobody was asked in this episode yet, so there is nothing to withdraw.
            return;
        }
        if (releases.withdraw(ownerId, activationId, me.personId())) {
            Instant now = business.now();
            store.auditAbout(ownerId, now, "WITHDRAWN", null, null, me.personId(), null);
            if (process.reported() && !any(process)) {
                // Nobody stands behind the report any more, so it ends unless somebody confirms in time (FR-ACT-17).
                store.save(process.withDue(ActivationEngine.REPORT_EXPIRED, now.plus(reportWindow())), security.now());
            }
            notices.changed(ownerId, me.personId());
        }
    }

    /** How long a report waits for the first confirmation. */
    Duration reportWindow() {
        Duration minimum = business.minimumWindow();
        return minimum.compareTo(REPORT_WINDOW) > 0 ? minimum : REPORT_WINDOW;
    }

    /** The number of confirmations of the current episode that count, for the dashboard. */
    int count(ActivationStore.Process process) {
        return releases.count(process.ownerId(), process.activationId());
    }

    private Task task(ActivationStore.Process process, TrustNetwork.Contact me) {
        UUID ownerId = process.ownerId();
        Map<UUID, ShareVault.Held> held = shares.heldBy(me.personId());
        Map<UUID, TrustNetwork.Contact> recipients = new HashMap<>();
        for (TrustNetwork.Contact contact : trust.contacts(ownerId)) {
            if (contact.recipient()) {
                recipients.put(contact.personId(), contact);
            }
        }
        List<TaskCapsule> tasks = new ArrayList<>();
        List<Blocked> blocked = new ArrayList<>();
        List<CapsuleCatalog.Committed> committed = new ArrayList<>(capsules.committedOf(ownerId));
        committed.sort(Comparator.comparing(CapsuleCatalog.Committed::id));
        Map<UUID, ShareVault.ShareSetState> sets = shares.find(committed.stream().map(CapsuleCatalog.Committed::id)
                .toList());
        for (CapsuleCatalog.Committed capsule : committed) {
            ShareVault.Held share = held.get(capsule.id());
            // A share sealed to an earlier key of this person cannot be opened on the phone any more.
            if (share == null || share.keyVersion() != capsule.keyVersion()
                    || !Arrays.equals(share.sealedToKey(), me.currentKey())) {
                continue;
            }
            List<TaskRecipient> listed = new ArrayList<>();
            for (UUID recipientId : capsule.recipientIds().stream().sorted().toList()) {
                TrustNetwork.Contact recipient = recipients.get(recipientId);
                // The Mini App refuses the whole task when the share does not name a recipient with this key
                // (FR-CRY-19), so nobody else may wait for them.
                if (recipient != null && "VERIFIED".equals(recipient.keyStatus()) && recipient.currentKey() != null
                        && Arrays.equals(sets.get(capsule.id()).recipients().get(recipientId),
                                recipient.currentKey())) {
                    listed.add(new TaskRecipient(recipientId, recipient.currentKey()));
                } else {
                    blocked.add(new Blocked(capsule.id(), recipientId));
                }
            }
            if (!listed.isEmpty()) {
                tasks.add(new TaskCapsule(capsule.id(), capsule.keyVersion(), share.sealedShare(), listed));
            }
        }
        if (tasks.isEmpty()) {
            // Nothing this person could re-seal: no current share sealed to their key that names a
            // recipient with a VERIFIED key.
            throw ApiException.notFound();
        }
        return new Task(ownerId, process.activationId(), me.personId(), tasks, blocked, false);
    }

    // An owner who no longer exists is skipped, and trustedContact then answers 404: the caller has no owner session
    // that a 401 could end.
    private void lockOwner(UUID ownerId) {
        ownerLock.lockAll(List.of(ownerId));
    }

    private TrustNetwork.Contact trustedContact(UUID ownerId, long telegramUserId) {
        return trust.contacts(ownerId).stream()
                .filter(contact -> contact.telegramUserId() == telegramUserId && contact.trustedPerson())
                .findFirst().orElseThrow(ApiException::notFound);
    }

    // The task of now: the confirmation, or after the release the new shares this person was asked for.
    private Task currentTask(ActivationStore.Process process, TrustNetwork.Contact me) {
        boolean released = "RELEASED".equals(process.state());
        if (!"AWAITING_CONFIRMATION".equals(process.state())
                && !(released && !releases.openRequestsOf(me.personId()).isEmpty())) {
            throw ApiException.conflict(NOT_AWAITING_CONFIRMATION, null);
        }
        if ("LOST".equals(me.keyStatus())) {
            throw ApiException.conflict(KEY_LOST, null);
        }
        return released ? requested(task(process, me), release.shareRequests(me)) : task(process, me);
    }

    // Only the pairs that were asked for; a share nobody reported is never replaced.
    private static Task requested(Task all, Set<ReleaseStore.ShareRequest> requests) {
        List<TaskCapsule> capsules = new ArrayList<>();
        for (TaskCapsule capsule : all.capsules()) {
            List<TaskRecipient> asked = capsule.recipients().stream().filter(recipient -> requests
                    .contains(new ReleaseStore.ShareRequest(capsule.capsuleId(), recipient.recipientId()))).toList();
            if (!asked.isEmpty()) {
                capsules.add(new TaskCapsule(capsule.capsuleId(), capsule.keyVersion(), capsule.sealedShare(), asked));
            }
        }
        if (capsules.isEmpty()) {
            throw ApiException.notFound();
        }
        return new Task(all.ownerId(), all.activationId(), all.trustedPersonId(), capsules, List.of(), true);
    }

    // Exactly the pairs of the task, once each, with the current key version of each capsule.
    private static void requireExactItems(Task task, List<Item> items) {
        Map<String, Integer> expected = new HashMap<>();
        for (TaskCapsule capsule : task.capsules()) {
            for (TaskRecipient recipient : capsule.recipients()) {
                expected.put(capsule.capsuleId() + "/" + recipient.recipientId(), capsule.keyVersion());
            }
        }
        Set<String> seen = new HashSet<>();
        for (Item item : items) {
            String pair = item.capsuleId() + "/" + item.recipientId();
            Integer version = expected.get(pair);
            if (version == null || version != item.keyVersion() || !seen.add(pair)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ITEMS_MISMATCH, null);
            }
        }
        if (seen.size() != expected.size()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ITEMS_MISMATCH, null);
        }
    }

    private void requireRecent(String issuedAt) {
        Instant issued;
        try {
            issued = OffsetDateTime.parse(issuedAt).toInstant();
        } catch (DateTimeParseException e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ISSUED_AT_OUT_OF_RANGE, null);
        }
        if (Duration.between(issued, security.now()).abs().compareTo(ISSUED_AT_TOLERANCE) > 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ISSUED_AT_OUT_OF_RANGE, null);
        }
    }
}
