package kz.dlp.trust;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Signatures;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The key of a Telegram user, one for every owner who accepted them (contract, "The person's key"; CON-02): key
 * checks (FR-CRY-10), a lost key and its replacement (FR-CRY-17), and giving up a role (FR-TRU-06). A change first
 * locks every owner of the person, in the order of their IDs, then the contact, so an owner's share commit never
 * sees half of a change.
 */
@Service
public class PersonKeys {

    /** Owners hear about failed key checks of one person at most this often (FR-NOT-05). */
    static final Duration CHECK_NOTICE_INTERVAL = Duration.ofHours(24);
    /** Loss reports and new keys per Telegram user, because each one notifies every owner. */
    static final int MAX_KEY_CHANGES = 5;
    static final Duration KEY_CHANGE_WINDOW = Duration.ofHours(24);

    /** A key-check challenge ({@code KeyCheckChallenge}). */
    public record Challenge(byte[] value, Instant expiresAt) {
    }

    private final PersonRepository persons;
    private final KeyCheckChallenges challenges;
    private final PersonNotices notices;
    private final Invitations invitations;
    private final OwnerLock ownerLock;
    private final SecurityClock clock;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    PersonKeys(PersonRepository persons, KeyCheckChallenges challenges, PersonNotices notices,
            Invitations invitations, OwnerLock ownerLock, SecurityClock clock, ApplicationEventPublisher events,
            TransactionTemplate transaction) {
        this.transaction = transaction;
        this.events = events;
        this.persons = persons;
        this.challenges = challenges;
        this.notices = notices;
        this.invitations = invitations;
        this.ownerLock = ownerLock;
        this.clock = clock;
    }

    /** {@code GET /mini/key-check}: 409 {@code NO_KEY} without a current key. */
    public Challenge challenge(long telegramUserId) {
        currentKey(telegramUserId);
        return challenges.issue(telegramUserId, clock.now());
    }

    /**
     * {@code POST /mini/key-check}. A failure and its notices are one transaction, which stays although the answer is
     * 422. It locks the owners before the contact, like every change here: a stored notice locks the row of its owner.
     */
    public void check(long telegramUserId, byte[] challenge, byte[] signature) {
        PersonRepository.ContactRow contact = currentKey(telegramUserId);
        Instant now = clock.now();
        if (!challenges.use(telegramUserId, challenge, now)) {
            throw ApiException.gone();
        }
        if (contact.publicKey() != null && Signatures.verifyKeyCheck(contact.publicKey(), challenge, signature)) {
            persons.keyChecked(contact.id(), now);
            return;
        }
        transaction.executeWithoutResult(status -> {
            List<PersonRepository.Link> links = lockOwners(contact.id());
            persons.keyCheckFailed(contact.id(), now);
            if (persons.claimCheckNotice(contact.id(), now, now.minus(CHECK_NOTICE_INTERVAL))) {
                links.forEach(notices::keyCheckFailed);
            }
        });
        throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, TrustCodes.KEY_CHECK_FAILED, null);
    }

    /** {@code POST /mini/key/lost}: a second report changes nothing and notifies nobody. */
    @Transactional
    public void reportLost(long telegramUserId) {
        PersonRepository.ContactRow found = persons.findContact(telegramUserId)
                .filter(contact -> contact.publicKey() != null)
                .orElseThrow(() -> ApiException.conflict(TrustCodes.NO_KEY, null));
        List<PersonRepository.Link> links = lockOwners(found.id());
        PersonRepository.ContactRow contact = persons.lockContact(found.id())
                .orElseThrow(() -> ApiException.conflict(TrustCodes.NO_KEY, null));
        if (contact.keyLost() || contact.publicKey() == null) {
            return;
        }
        Instant now = clock.now();
        limitKeyChanges(contact.id(), now);
        persons.markLost(contact.id(), contact.publicKey(), now);
        persons.recordKeyChange(contact.id(), now);
        challenges.forget(telegramUserId);
        links.forEach(notices::keyLost);
        links.forEach(link -> events.publishEvent(new TrustChanged(link.ownerId())));
    }

    /**
     * {@code PUT /mini/key}: only after a loss report, and never a lost key. The new key is UNVERIFIED for every
     * owner, who are notified.
     */
    @Transactional
    public Invitations.Profile replace(long telegramUserId, byte[] publicKey) {
        if (publicKey.length != Signatures.PUBLIC_KEY_BYTES) {
            throw ApiException.invalid("Invalid value: publicKey.");
        }
        PersonRepository.ContactRow found = persons.findContact(telegramUserId)
                .filter(PersonRepository.ContactRow::keyLost)
                .orElseThrow(() -> ApiException.conflict(TrustCodes.KEY_NOT_LOST, null));
        List<PersonRepository.Link> links = lockOwners(found.id());
        PersonRepository.ContactRow contact = persons.lockContact(found.id())
                .orElseThrow(() -> ApiException.conflict(TrustCodes.KEY_NOT_LOST, null));
        if (!contact.keyLost()) {
            throw ApiException.conflict(TrustCodes.KEY_NOT_LOST, null);
        }
        if (persons.wasLost(contact.id(), publicKey)) {
            throw ApiException.invalid("Invalid value: publicKey was reported lost.");
        }
        Instant now = clock.now();
        limitKeyChanges(contact.id(), now);
        persons.replaceKey(contact.id(), publicKey, now);
        persons.recordKeyChange(contact.id(), now);
        links.forEach(notices::newKey);
        links.forEach(link -> events.publishEvent(new TrustChanged(link.ownerId())));
        return invitations.profile(telegramUserId);
    }

    /**
     * {@code POST /mini/owners/{ownerId}/decline-role}: like a declined invitation, the name and phone are deleted
     * (FR-INV-08); the owner is told with the name read before.
     */
    @Transactional
    public void declineRole(long telegramUserId, UUID ownerId) {
        PersonRepository.ContactRow contact = persons.findContact(telegramUserId).orElseThrow(ApiException::notFound);
        ownerLock.lockAll(List.of(ownerId));
        PersonRepository.Link link = persons.link(contact.id(), ownerId).orElseThrow(ApiException::notFound);
        persons.decline(link.personId());
        notices.roleDeclined(link);
        events.publishEvent(new TrustChanged(ownerId));
    }

    private PersonRepository.ContactRow currentKey(long telegramUserId) {
        return persons.findContact(telegramUserId)
                .filter(contact -> contact.publicKey() != null && !contact.keyLost())
                .orElseThrow(() -> ApiException.conflict(TrustCodes.NO_KEY, null));
    }

    // Locks the owners of the person's links, then reads the links again: one may have been declined meanwhile.
    private List<PersonRepository.Link> lockOwners(UUID contactId) {
        ownerLock.lockAll(persons.links(contactId).stream().map(PersonRepository.Link::ownerId).toList());
        return persons.links(contactId);
    }

    private void limitKeyChanges(UUID contactId, Instant now) {
        List<Instant> recent = persons.keyChangesSince(contactId, now.minus(KEY_CHANGE_WINDOW));
        if (recent.size() >= MAX_KEY_CHANGES) {
            throw ApiException.rateLimited(Duration.between(now, recent.getFirst().plus(KEY_CHANGE_WINDOW)));
        }
    }
}
