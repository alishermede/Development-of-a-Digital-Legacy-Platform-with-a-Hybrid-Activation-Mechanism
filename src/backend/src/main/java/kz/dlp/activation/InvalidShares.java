package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.RateLimiter;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A released capsule that no k of its shares open (FR-CRY-15; contract, "Activation"; design in
 * {@code docs/verification/dip43/invalid-shares.md}). The server cannot check a share. So a report only asks trusted
 * persons for a share, and only those who can add something; it never changes k, the release or a stored share. They
 * answer through {@link Confirmations}, with the signature of a confirmation.
 *
 * <p>Messages go after the commit through {@link MessageQueue}, so a slow channel holds no lock, connection or request.
 * A trusted person and an owner get at most one in 24 hours, whatever the number of capsules. What was not sent, because
 * of that limit, a full queue, a restart or channels that refused it, is found in the tables by {@link #sendWaiting}.
 */
@Service
public class InvalidShares {

    static final RateLimiter.Limit REPORTS = new RateLimiter.Limit("invalid-shares", 20, Duration.ofHours(1));
    /** Every report asks several people, so there is one a day for a recipient's capsule, and a few a month. */
    static final Duration REPORT_INTERVAL = Duration.ofHours(24);
    static final int MAX_REPORTS = 5;
    static final Duration REPORTS_WINDOW = Duration.ofDays(30);
    /** A trusted person, and the owner, get at most one message this often, by the real clock. */
    static final Duration MESSAGE_INTERVAL = Duration.ofHours(24);
    /** A message that no channel accepted is tried again this soon. */
    static final Duration MESSAGE_RETRY = Duration.ofHours(1);
    /** A message that could not go for so long is given up; the Mini App still shows the request. */
    static final Duration MESSAGE_LIMIT = Duration.ofDays(7);

    static final String SHARES_CHANGED = "SHARES_CHANGED";
    static final String KEY_NOT_VERIFIED = "KEY_NOT_VERIFIED";
    static final String REPORT_LIMIT = "REPORT_LIMIT";

    /** {@code InvalidSharesResult.outcome}. */
    public enum Outcome { REQUESTED, NOT_ENOUGH_PERSONS }

    private final ActivationStore store;
    private final ReleaseStore releases;
    private final Release release;
    private final TrustNetwork trust;
    private final ShareVault shares;
    private final CapsuleCatalog capsules;
    private final MessageQueue messages;
    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private final OwnerLock ownerLock;
    private final RateLimiter limiter;
    private final BusinessClock business;
    private final SecurityClock security;

    InvalidShares(ActivationStore store, ReleaseStore releases, Release release, TrustNetwork trust, ShareVault shares,
            CapsuleCatalog capsules, MessageQueue messages, Outbox outbox, TransactionTemplate transaction,
            OwnerLock ownerLock, RateLimiter limiter, BusinessClock business, SecurityClock security) {
        this.store = store;
        this.releases = releases;
        this.release = release;
        this.trust = trust;
        this.shares = shares;
        this.capsules = capsules;
        this.messages = messages;
        this.outbox = outbox;
        this.transaction = transaction;
        this.ownerLock = ownerLock;
        this.limiter = limiter;
        this.business = business;
        this.security = security;
    }

    /** {@code POST /mini/capsules/{capsuleId}/invalid-shares}. */
    @Transactional
    public Outcome report(long telegramUserId, UUID capsuleId, Collection<byte[]> reported) {
        limiter.acquire(REPORTS, Long.toString(telegramUserId));
        UUID ownerId = capsules.byId(capsuleId).orElseThrow(ApiException::notFound).ownerId();
        ownerLock.lockAll(List.of(ownerId));
        Release.Access access = release.access(telegramUserId, capsuleId);
        TrustNetwork.Contact recipient = access.contact();
        if (!"VERIFIED".equals(recipient.keyStatus())) {
            throw ApiException.conflict(KEY_NOT_VERIFIED, null);
        }
        Map<UUID, byte[]> current = release.sharesOf(access);
        Set<UUID> bad = senders(current, reported);
        List<TrustNetwork.Contact> askable = askable(access, current.keySet(), bad);
        // When every share was reported, nobody knows which are good, so each may still be one of the k.
        boolean allReported = bad.size() == current.size();
        Set<UUID> usable = new HashSet<>(current.keySet());
        askable.forEach(person -> usable.remove(person.personId()));
        if (!allReported) {
            usable.removeAll(bad);
        }
        int k = shares.find(List.of(capsuleId)).get(capsuleId).k();
        if (askable.isEmpty() || askable.size() + usable.size() < k) {
            return Outcome.NOT_ENOUGH_PERSONS;
        }
        requireWithinLimits(capsuleId, recipient.personId());
        ask(ownerId, capsuleId, recipient.personId(), askable);
        return Outcome.REQUESTED;
    }

    /**
     * A valid answer to the requests of this person: the shares are stored, and their recipients told after the commit.
     */
    void answered(UUID ownerId, UUID activationId, UUID personId, String issuedAt, byte[] signature,
            List<ReleaseStore.Item> items) {
        releases.answerShareRequests(ownerId, activationId, personId, issuedAt, signature, items);
        store.auditAbout(ownerId, business.now(), "SHARE_SENT", null, null, personId, null);
        Set<UUID> recipients = items.stream().map(ReleaseStore.Item::recipientId).collect(Collectors.toSet());
        for (TrustNetwork.Contact contact : trust.contacts(ownerId)) {
            if (recipients.contains(contact.personId())) {
                String text = InvalidShareTexts.of(String.valueOf(contact.language())).newShare;
                outbox.enqueue(Message.toPerson(ProcessDeliveries.SHARE_ARRIVED, ownerId, contact.personId())
                        .about(activationId, null, personId), release.personContents(contact, text));
            }
        }
    }

    /**
     * Queues the messages that are still to be sent; the periodic job runs it. While the queue works on earlier
     * messages the run is skipped, so a slow channel does not fill the queue with the same ones.
     */
    public void sendWaiting() {
        waiting().run();
    }

    /** Reads what is still to be sent; the result queues it. */
    Runnable waiting() {
        List<ReleaseStore.ShareNotice> found = messages.pending() > 0 ? List.of()
                : releases.waitingNotices(security.now(), MESSAGE_INTERVAL, MESSAGE_RETRY, MESSAGE_LIMIT);
        return () -> found.forEach(notice -> messages.sendAfterCommit(() -> send(notice)));
    }

    // The persons whose shares these are; a value that is not a share of now was replaced meanwhile.
    private static Set<UUID> senders(Map<UUID, byte[]> current, Collection<byte[]> reported) {
        Set<UUID> senders = new HashSet<>();
        for (byte[] value : reported) {
            List<UUID> sent = current.entrySet().stream().filter(share -> Arrays.equals(share.getValue(), value))
                    .map(Map.Entry::getKey).toList();
            if (sent.isEmpty()) {
                throw ApiException.conflict(SHARES_CHANGED, null);
            }
            senders.addAll(sent);
        }
        return senders;
    }

    // Who can add something: with a share they can still open, and none sent for this recipient, or one that did not
    // work. A person who was asked before and has not answered is asked again.
    private List<TrustNetwork.Contact> askable(Release.Access access, Set<UUID> sent, Set<UUID> bad) {
        UUID capsuleId = access.capsule().id();
        Set<UUID> asked = releases.openRequestsFor(capsuleId, access.contact().personId());
        List<TrustNetwork.Contact> askable = new ArrayList<>();
        for (TrustNetwork.Contact person : trust.contacts(access.contact().ownerId())) {
            UUID id = person.personId();
            ShareVault.Held held = person.trustedPerson() && "VERIFIED".equals(person.keyStatus())
                    ? shares.heldBy(id).get(capsuleId) : null;
            if (held != null && held.keyVersion() == access.capsule().keyVersion()
                    && Arrays.equals(held.sealedToKey(), person.currentKey())
                    && (!sent.contains(id) || bad.contains(id) || asked.contains(id))) {
                askable.add(person);
            }
        }
        return askable;
    }

    private void requireWithinLimits(UUID capsuleId, UUID recipientId) {
        List<Instant> reports = releases.shareReports(capsuleId, recipientId,
                security.now().minus(REPORTS_WINDOW));
        if (reports.size() >= MAX_REPORTS) {
            throw ApiException.conflict(REPORT_LIMIT, null);
        }
        if (!reports.isEmpty()) {
            Duration left = Duration.between(security.now(), reports.getLast().plus(REPORT_INTERVAL));
            if (left.isPositive()) {
                throw ApiException.rateLimited(left);
            }
        }
    }

    // Runs under the owner lock, so a message whose right was taken before this commit does not count for the request.
    private void ask(UUID ownerId, UUID capsuleId, UUID recipientId, List<TrustNetwork.Contact> askable) {
        Instant now = security.now();
        releases.reportShares(capsuleId, recipientId, now);
        store.auditAbout(ownerId, business.now(), "SHARES_REQUESTED", null, null, recipientId, capsuleId);
        for (TrustNetwork.Contact person : askable) {
            releases.requestShare(capsuleId, recipientId, person.personId(), now);
            messages.sendAfterCommit(() -> send(new ReleaseStore.ShareNotice(ownerId, person.personId())));
        }
        messages.sendAfterCommit(() -> send(new ReleaseStore.ShareNotice(ownerId, null)));
    }

    // The right to send is taken, and the message stored, in a short transaction; it goes after it, with no lock and no
    // connection.
    private void send(ReleaseStore.ShareNotice notice) {
        UUID message = transaction.execute(status -> notice.personId() == null ? takeForOwner(notice)
                : takeForPerson(notice));
        if (message != null) {
            outbox.send(message);
        }
    }

    private @Nullable UUID takeForOwner(ReleaseStore.ShareNotice notice) {
        UUID ownerId = notice.ownerId();
        if (!claim(notice)) {
            return null;
        }
        InvalidShareTexts texts = InvalidShareTexts.of(store.owner(ownerId).language());
        Message message = Message.toOwner(ProcessDeliveries.SHARES_REPORTED, ownerId);
        outbox.store(message, release.ownerContents(ownerId,
                release.message(texts.ownerSubject, texts.owner.formatted(release.cabinet()))));
        return message.id();
    }

    private @Nullable UUID takeForPerson(ReleaseStore.ShareNotice notice) {
        TrustNetwork.Contact person = claimFor(notice);
        if (person == null) {
            return null;
        }
        String ownerName = store.owner(notice.ownerId()).name();
        String text = InvalidShareTexts.of(String.valueOf(person.language())).askTrusted
                .formatted(ownerName == null ? "" : ownerName);
        Message message = Message.toPerson(ProcessDeliveries.SHARE_REQUEST, notice.ownerId(), person.personId());
        outbox.store(message, release.personContents(person, text));
        return message.id();
    }

    /** A channel took the message to a trusted person, or to the owner when {@code personId} is null. */
    void taken(UUID ownerId, @Nullable UUID personId) {
        releases.noticeAccepted(new ReleaseStore.ShareNotice(ownerId, personId));
    }

    /** Whether this trusted person still has a share to send. */
    boolean requestOpen(UUID ownerId, UUID personId) {
        return trust.contacts(ownerId).stream().filter(contact -> contact.personId().equals(personId))
                .anyMatch(contact -> !release.shareRequests(contact).isEmpty());
    }

    private boolean claim(ReleaseStore.ShareNotice notice) {
        ownerLock.lockAll(List.of(notice.ownerId()));
        return releases.claimNotice(notice, security.now(), MESSAGE_INTERVAL, MESSAGE_RETRY);
    }

    // Read again: the person may have answered, given up the role or lost the key since the report.
    private TrustNetwork.@Nullable Contact claimFor(ReleaseStore.ShareNotice notice) {
        ownerLock.lockAll(List.of(notice.ownerId()));
        return trust.contacts(notice.ownerId()).stream()
                .filter(contact -> contact.personId().equals(notice.personId()))
                .filter(contact -> !release.shareRequests(contact).isEmpty())
                .filter(contact -> claim(notice)).findFirst().orElse(null);
    }
}
