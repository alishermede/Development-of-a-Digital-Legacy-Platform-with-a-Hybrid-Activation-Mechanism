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
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.RateLimiter;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A released capsule that no k of its shares open (FR-CRY-15; contract, "Activation"; design in
 * {@code docs/verification/dip43/invalid-shares.md}). The server cannot check a share. So a report only asks trusted
 * persons for a share, and only those who can add something; it never changes k, the release or a stored share. They
 * answer through {@link Confirmations}, with the signature of a confirmation.
 */
@Service
public class InvalidShares {

    static final RateLimiter.Limit REPORTS = new RateLimiter.Limit("invalid-shares", 20, Duration.ofHours(1));
    /** Every report writes to several people, so there is one a day for a recipient's capsule, and a few in total. */
    static final Duration REPORT_INTERVAL = Duration.ofHours(24);
    static final int MAX_REPORTS = 5;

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
    private final OwnerLock ownerLock;
    private final RateLimiter limiter;
    private final BusinessClock business;
    private final SecurityClock security;

    InvalidShares(ActivationStore store, ReleaseStore releases, Release release, TrustNetwork trust, ShareVault shares,
            CapsuleCatalog capsules, OwnerLock ownerLock, RateLimiter limiter, BusinessClock business,
            SecurityClock security) {
        this.store = store;
        this.releases = releases;
        this.release = release;
        this.trust = trust;
        this.shares = shares;
        this.capsules = capsules;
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

    /** A valid answer to the requests of this person: the shares are stored and their recipients told. */
    void answered(UUID ownerId, UUID personId, String issuedAt, byte[] signature, List<ReleaseStore.Item> items) {
        Instant now = business.now();
        Set<UUID> recipients = new HashSet<>();
        for (ReleaseStore.Item item : items) {
            releases.answerShareRequest(personId, issuedAt, signature, item);
            recipients.add(item.recipientId());
        }
        store.auditAbout(ownerId, now, "SHARE_SENT", null, null, personId, null);
        for (TrustNetwork.Contact contact : trust.contacts(ownerId)) {
            if (recipients.contains(contact.personId())) {
                release.tell(contact, InvalidShareTexts.of(String.valueOf(contact.language())).newShare, null, now);
            }
        }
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
        List<Instant> reports = releases.shareReports(capsuleId, recipientId);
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

    private void ask(UUID ownerId, UUID capsuleId, UUID recipientId, List<TrustNetwork.Contact> askable) {
        Instant now = business.now();
        releases.reportShares(capsuleId, recipientId, security.now());
        store.auditAbout(ownerId, now, "SHARES_REQUESTED", null, null, recipientId, capsuleId);
        ActivationStore.Owner owner = store.owner(ownerId);
        String ownerName = owner.name() == null ? "" : owner.name();
        for (TrustNetwork.Contact person : askable) {
            releases.requestShare(capsuleId, recipientId, person.personId());
            String text = InvalidShareTexts.of(String.valueOf(person.language())).askTrusted.formatted(ownerName);
            release.tell(person, text, null, now);
        }
        InvalidShareTexts texts = InvalidShareTexts.of(owner.language());
        release.tellOwner(ownerId, texts.ownerSubject, texts.owner.formatted(release.cabinet()), now);
    }
}
