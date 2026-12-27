package kz.dlp.trust;

import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.data.ActivationPhase;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.text.Names;
import kz.dlp.shares.ShareVault;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An owner's trusted persons and recipients (FR-OWN-06) and their invitations (FR-INV-02, FR-INV-06). Invitation
 * times use the real clock. An invitation carries what its SMS needs; {@link InvitationSms} sends it after the
 * transaction, so the person exists before the link can be opened. The owner can also share the bot link from their
 * own Telegram (FR-INV-03). An owner without a name cannot invite: the person must know who invites them (FR-INV-04).
 */
@Service
class Persons {

    /** Persons who did not decline. */
    static final int MAX_PERSONS = 20;
    /** All entries, with the declined ones that the owner has not deleted. */
    static final int MAX_ENTRIES = 100;
    static final int MAX_TRUSTED_PERSONS = 5;
    static final int MAX_INVITATIONS = 20;
    static final Duration INVITATION_WINDOW = Duration.ofHours(24);
    static final Duration INVITATION_LIFETIME = Duration.ofDays(14);

    /**
     * An invitation as the owner gets it, the link with the token shown once, and what its SMS needs: the ID of
     * the message, the roles, and the owner's name and language.
     */
    record Invitation(UUID personId, UUID smsId, String botLink, Instant expiresAt, boolean trustedPerson,
            boolean recipient, String ownerName, String ownerLanguage) {
    }

    private final PersonRepository persons;
    private final InvitationLinks links;
    private final InvitationSms sms;
    private final ShareVault shares;
    private final OwnerLock ownerLock;
    private final ActivationPhase phase;
    private final ApplicationEventPublisher events;
    private final SecurityClock clock;

    Persons(PersonRepository persons, InvitationLinks links, InvitationSms sms, ShareVault shares,
            OwnerLock ownerLock, ActivationPhase phase, SecurityClock clock, ApplicationEventPublisher events) {
        this.phase = phase;
        this.events = events;
        this.persons = persons;
        this.links = links;
        this.sms = sms;
        this.shares = shares;
        this.ownerLock = ownerLock;
        this.clock = clock;
    }

    List<PersonRepository.PersonRow> list(UUID ownerId) {
        return persons.findByOwner(ownerId);
    }

    @Transactional
    Invitation create(UUID ownerId, String name, String phone, boolean trustedPerson, boolean recipient) {
        String cleanName = cleanName(name);
        if (!trustedPerson && !recipient) {
            throw ApiException.invalid("Invalid value: roles.");
        }
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        String ownerName = requireName(ownerId);
        if (persons.phoneTaken(ownerId, phone)) {
            throw ApiException.conflict(TrustCodes.PERSON_EXISTS, null);
        }
        List<PersonRepository.PersonRow> existing = persons.findByOwner(ownerId);
        long active = existing.stream().filter(person -> !person.gone()).count();
        if (existing.size() >= MAX_ENTRIES || active >= MAX_PERSONS
                || (trustedPerson && trustedCount(ownerId) >= MAX_TRUSTED_PERSONS)) {
            throw ApiException.conflict(TrustCodes.LIMIT_REACHED, null);
        }
        Instant now = clock.now();
        countInvitation(ownerId, now);
        Tokens.Issued token = Tokens.issue();
        UUID id = UUID.randomUUID();
        Instant expiresAt = now.plus(INVITATION_LIFETIME);
        persons.insert(id, ownerId, cleanName, phone, trustedPerson, recipient, token.hash(), expiresAt, now);
        Invitation invitation = new Invitation(id, UUID.randomUUID(), links.link(token.value()), expiresAt,
                trustedPerson, recipient, ownerName, persons.ownerLanguage(ownerId));
        sms.store(ownerId, invitation);
        return invitation;
    }

    /** New name and roles; {@code null} keeps the current value. */
    @Transactional
    PersonRepository.PersonRow update(UUID ownerId, UUID personId, @Nullable String name,
            @Nullable Boolean trustedPerson, @Nullable Boolean recipient) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        PersonRepository.PersonRow person = persons.find(ownerId, personId).orElseThrow(ApiException::notFound);
        boolean newTrusted = trustedPerson == null ? person.trustedPerson() : trustedPerson;
        boolean newRecipient = recipient == null ? person.recipient() : recipient;
        if (!newTrusted && !newRecipient) {
            throw ApiException.invalid("Invalid value: roles.");
        }
        if (person.recipient() && !newRecipient && persons.isRecipientOfACapsule(personId)) {
            throw ApiException.conflict(TrustCodes.RECIPIENT_IN_USE, null);
        }
        if (!person.gone() && !person.trustedPerson() && newTrusted
                && trustedCount(ownerId) >= MAX_TRUSTED_PERSONS) {
            throw ApiException.conflict(TrustCodes.LIMIT_REACHED, null);
        }
        if (person.trustedPerson() && !newTrusted) {
            shares.deleteSharesOf(personId);
        }
        // A name deleted after a decline or expiry (FR-INV-08) is not set again.
        String newName = person.name() == null ? null : name == null ? person.name() : cleanName(name);
        persons.update(personId, newName, newTrusted, newRecipient);
        events.publishEvent(new TrustChanged(ownerId));
        return persons.find(ownerId, personId).orElseThrow();
    }

    @Transactional
    void delete(UUID ownerId, UUID personId) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        persons.find(ownerId, personId).orElseThrow(ApiException::notFound);
        if (persons.isRecipientOfACapsule(personId)) {
            throw ApiException.conflict(TrustCodes.RECIPIENT_IN_USE, null);
        }
        // Sealed shares of the person go with the row; the share sets then have fewer than n shares.
        persons.delete(personId);
        events.publishEvent(new TrustChanged(ownerId));
    }

    @Transactional
    Invitation resend(UUID ownerId, UUID personId) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        PersonRepository.PersonRow person = persons.find(ownerId, personId).orElseThrow(ApiException::notFound);
        if ("ACCEPTED".equals(person.invitation())) {
            throw ApiException.conflict(TrustCodes.INVITATION_ACCEPTED, null);
        }
        if ("DECLINED".equals(person.invitation()) || person.phone() == null) {
            throw ApiException.conflict(TrustCodes.INVITATION_CLOSED, null);
        }
        String ownerName = requireName(ownerId);
        Instant now = clock.now();
        countInvitation(ownerId, now);
        Tokens.Issued token = Tokens.issue();
        Instant expiresAt = now.plus(INVITATION_LIFETIME);
        persons.replaceInvitation(personId, token.hash(), expiresAt);
        Invitation invitation = new Invitation(personId, UUID.randomUUID(), links.link(token.value()), expiresAt,
                person.trustedPerson(), person.recipient(), ownerName, persons.ownerLanguage(ownerId));
        sms.store(ownerId, invitation);
        return invitation;
    }

    /** Marks the key whose safety code the owner compared, if it is still the person's current key (FR-CRY-11). */
    @Transactional
    void verifyKey(UUID ownerId, UUID personId, byte[] publicKey) {
        if (publicKey.length != 32) {
            throw ApiException.invalid("Invalid value: publicKey.");
        }
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        PersonRepository.PersonRow person = persons.find(ownerId, personId).orElseThrow(ApiException::notFound);
        if (person.currentKey() == null || person.keyLost()
                || !MessageDigest.isEqual(person.currentKey(), publicKey)) {
            throw ApiException.conflict(TrustCodes.KEY_CHANGED, null);
        }
        persons.markVerified(personId, publicKey);
    }

    private String requireName(UUID ownerId) {
        String name = persons.ownerName(ownerId);
        if (name == null) {
            throw ApiException.conflict(TrustCodes.NAME_REQUIRED, null);
        }
        return name;
    }

    private long trustedCount(UUID ownerId) {
        return persons.findByOwner(ownerId).stream().filter(person -> person.trustedPerson() && !person.gone()).count();
    }

    // At most MAX_INVITATIONS new or resent invitations per owner in 24 hours: each may cost an SMS.
    private void countInvitation(UUID ownerId, Instant now) {
        List<Instant> recent = persons.invitationsSince(ownerId, now.minus(INVITATION_WINDOW));
        if (recent.size() >= MAX_INVITATIONS) {
            throw ApiException.rateLimited(Duration.between(now, recent.getFirst().plus(INVITATION_WINDOW)));
        }
        persons.recordInvitation(ownerId, now);
    }

    /** Spaces around the name are removed; control characters anywhere in it are refused (contract). */
    private static String cleanName(String name) {
        String clean = name.strip();
        if (clean.isEmpty() || Names.hasControlCharacters(name)) {
            throw ApiException.invalid("Invalid value: name.");
        }
        return clean;
    }
}
