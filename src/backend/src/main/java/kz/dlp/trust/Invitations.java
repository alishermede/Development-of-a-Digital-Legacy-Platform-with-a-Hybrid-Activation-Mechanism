package kz.dlp.trust;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How an invited person accepts or declines (contract, "Invitations"; FR-INV-04 to FR-INV-08). The bot binds an
 * invitation to the Telegram user who shared their own contact with the invited number; the Mini App of that user then
 * accepts with a key, or declines. Every change takes the owner lock, like the owner's own changes.
 */
@Service
public class Invitations {

    /** The start parameter of the bot link before the token ({@code InvitationLinks}). */
    public static final String START_PREFIX = "inv_";

    /** What the bot shows after Start. */
    public record ForBot(String ownerName, boolean trustedPerson, boolean recipient) {
    }

    /** The result of a shared contact. */
    public enum Binding {
        /** The number matched; the invitation is bound to this Telegram user. */
        BOUND,
        /** Another number than the invited one. */
        NUMBER_MISMATCH,
        /** This owner already has another person bound to this Telegram user. */
        ALREADY_LINKED,
        /** The link is unknown, replaced, expired, used, declined, or bound to someone else. */
        GONE
    }

    /** The welcome screen of the Mini App ({@code InvitationDetails}). */
    public record Details(String ownerName, boolean trustedPerson, boolean recipient, boolean phoneVerified,
            Instant expiresAt) {
    }

    /** One owner of the person in the Mini App ({@code MiniMe.roles}). */
    public record OwnerRole(UUID ownerId, String ownerName, boolean trustedPerson, boolean recipient) {
    }

    /** The Mini App's view of its user ({@code MiniMe}). */
    public record Profile(@Nullable String language, String keyStatus, byte @Nullable [] publicKey,
            List<OwnerRole> roles) {
    }

    private final PersonRepository persons;
    private final PersonNotices notices;
    private final Outbox outbox;
    private final OwnerLock ownerLock;
    private final SecurityClock clock;

    Invitations(PersonRepository persons, PersonNotices notices, Outbox outbox, OwnerLock ownerLock,
            SecurityClock clock) {
        this.outbox = outbox;
        this.persons = persons;
        this.notices = notices;
        this.ownerLock = ownerLock;
        this.clock = clock;
    }

    /** The invitation of a link, if this Telegram user may use it. Reading changes nothing. */
    public Optional<ForBot> forBot(String token, long telegramUserId) {
        return usable(token, telegramUserId)
                .map(row -> new ForBot(ownerName(row), row.trustedPerson(), row.recipient()));
    }

    /**
     * A contact the bot received. The caller has checked that it is the sender's own contact
     * ({@code contact.user_id} equals {@code from.id}, FR-INV-05); here its number is compared with the invited one.
     */
    @Transactional
    public Binding bindContact(String token, long telegramUserId, String phoneNumber) {
        PersonRepository.InvitationRow row = lockedUsable(token, telegramUserId).orElse(null);
        if (row == null) {
            return Binding.GONE;
        }
        if (row.phone() == null || !row.phone().equals(normalise(phoneNumber))) {
            return Binding.NUMBER_MISMATCH;
        }
        PersonRepository.ContactRow contact = persons.contact(telegramUserId, clock.now());
        if (persons.contactTakenByAnother(row.ownerId(), contact.id(), row.personId())) {
            return Binding.ALREADY_LINKED;
        }
        persons.bindContact(row.personId(), contact.id());
        return Binding.BOUND;
    }

    /** {@code GET /mini/invitations/{token}}: 410 for a link this user cannot use. */
    public Details details(String token, long telegramUserId) {
        PersonRepository.InvitationRow row = usable(token, telegramUserId).orElseThrow(ApiException::gone);
        return new Details(ownerName(row), row.trustedPerson(), row.recipient(),
                row.boundTelegramUserId() != null, row.expiresAt());
    }

    /**
     * {@code POST /mini/invitations/{token}/accept}. One Telegram user has one key for all owners (CON-02): a key
     * registered before must be the same, and a key reported lost is replaced only through {@code PUT /mini/key}.
     */
    @Transactional
    public Profile accept(String token, long telegramUserId, boolean consent, byte[] publicKey,
            @Nullable String language) {
        if (!consent) {
            throw ApiException.invalid("Invalid value: consent.");
        }
        if (publicKey.length != 32) {
            throw ApiException.invalid("Invalid value: publicKey.");
        }
        PersonRepository.InvitationRow row = lockedUsable(token, telegramUserId).orElseThrow(ApiException::gone);
        if (row.boundTelegramUserId() == null) {
            throw ApiException.forbidden(TrustCodes.PHONE_NOT_VERIFIED);
        }
        // Invitations of other owners share the contact: lock it, then compare with the key registered meanwhile.
        PersonRepository.ContactRow contact = persons.lockContactOf(telegramUserId).orElseThrow();
        if (contact.keyLost()
                || (contact.publicKey() != null && !MessageDigest.isEqual(contact.publicKey(), publicKey))) {
            throw ApiException.conflict(TrustCodes.KEY_MISMATCH, null);
        }
        Instant now = clock.now();
        persons.registerKey(contact.id(), publicKey, language, now);
        persons.accept(row.personId(), now);
        outbox.dropTo(row.ownerId(), row.personId(), TrustDeliveries.INVITATION);
        return profile(telegramUserId);
    }

    /** {@code POST /mini/invitations/{token}/decline}: needs no shared contact (contract). */
    @Transactional
    public void decline(String token, long telegramUserId) {
        PersonRepository.InvitationRow row = lockedUsable(token, telegramUserId).orElseThrow(ApiException::gone);
        // Read before the name goes (FR-INV-08).
        PersonRepository.Link link = persons.linkOf(row.personId());
        persons.decline(row.personId());
        outbox.dropTo(row.ownerId(), row.personId(), TrustDeliveries.INVITATION);
        notices.invitationDeclined(link);
    }

    /** {@code GET /mini/me}. */
    public Profile profile(long telegramUserId) {
        PersonRepository.ContactRow contact = persons.findContact(telegramUserId).orElse(null);
        if (contact == null) {
            return new Profile(null, "NONE", null, List.of());
        }
        List<PersonRepository.AcceptedRow> accepted = persons.acceptedBy(contact.id());
        List<OwnerRole> roles = accepted.stream().map(row -> new OwnerRole(row.ownerId(),
                row.ownerName() == null ? "" : row.ownerName(), row.trustedPerson(), row.recipient())).toList();
        byte[] key = contact.publicKey();
        String keyStatus;
        if (key == null) {
            keyStatus = "NONE";
        } else if (contact.keyLost()) {
            keyStatus = "LOST";
        } else {
            boolean everyOwnerCompared = !accepted.isEmpty() && accepted.stream()
                    .allMatch(row -> row.verifiedKey() != null && MessageDigest.isEqual(row.verifiedKey(), key));
            keyStatus = everyOwnerCompared ? "VERIFIED" : "UNVERIFIED";
        }
        return new Profile(contact.language(), keyStatus, contact.keyLost() ? null : key, roles);
    }

    private Optional<PersonRepository.InvitationRow> usable(String token, long telegramUserId) {
        byte[] hash = Tokens.hash(token);
        if (hash == null) {
            return Optional.empty();
        }
        Instant now = clock.now();
        return persons.findInvitation(hash).filter(row -> row.usableBy(telegramUserId, now));
    }

    // Under the owner lock, read again: a resend, a deletion or another tab may have changed the invitation.
    private Optional<PersonRepository.InvitationRow> lockedUsable(String token, long telegramUserId) {
        byte[] hash = Tokens.hash(token);
        if (hash == null) {
            return Optional.empty();
        }
        PersonRepository.InvitationRow first = persons.findInvitation(hash).orElse(null);
        if (first == null) {
            return Optional.empty();
        }
        ownerLock.lock(first.ownerId());
        return usable(token, telegramUserId);
    }

    // Telegram may send the number with or without "+"; the owner typed +7 and 10 digits.
    private static String normalise(String phoneNumber) {
        return "+" + phoneNumber.replaceAll("[^0-9]", "");
    }

    private static String ownerName(PersonRepository.InvitationRow row) {
        return row.ownerName() == null ? "" : row.ownerName();
    }
}
