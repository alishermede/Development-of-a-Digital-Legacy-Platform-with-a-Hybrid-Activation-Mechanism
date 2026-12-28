package kz.dlp.trust;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** What other modules may ask about an owner's trusted persons and recipients. */
@Component
public class TrustNetwork {

    private final PersonRepository persons;

    TrustNetwork(PersonRepository persons) {
        this.persons = persons;
    }

    /**
     * The owner's k: saved in the activation settings, or the default of FR-ACT-04 (1 while the owner has one trusted
     * person, otherwise 2). The first commit of shares saves the k in force ({@code SharesCommitted}), so the default
     * moves with the number of trusted persons only until then. Read here because k counts trusted persons; capsules
     * check their shares against it.
     */
    public int k(UUID ownerId) {
        Integer saved = persons.savedK(ownerId);
        if (saved != null) {
            return saved;
        }
        return trustedPersonCount(ownerId) == 1 ? 1 : DEFAULT_K;
    }

    /** k of FR-ACT-04 for an owner with two or more trusted persons. */
    public static final int DEFAULT_K = 2;

    /** The owner's trusted persons without those who declined. */
    public int trustedPersonCount(UUID ownerId) {
        return (int) persons.findByOwner(ownerId).stream()
                .filter(person -> person.trustedPerson() && !person.gone()).count();
    }

    /** IDs of the owner's trusted persons, whatever their key status. */
    public Set<UUID> trustedPersons(UUID ownerId) {
        return persons.findByOwner(ownerId).stream().filter(PersonRepository.PersonRow::trustedPerson)
                .map(PersonRepository.PersonRow::id).collect(Collectors.toSet());
    }

    /** The owner's trusted persons whose key is VERIFIED, with that key: the holders of shares (FR-CRY-17). */
    public Map<UUID, byte[]> verifiedTrustedPersons(UUID ownerId) {
        return verified(ownerId, PersonRepository.PersonRow::trustedPerson);
    }

    /** The owner's recipients whose key is VERIFIED, with that key: whom shares can name (FR-CRY-19). */
    public Map<UUID, byte[]> verifiedRecipients(UUID ownerId) {
        return verified(ownerId, PersonRepository.PersonRow::recipient);
    }

    private Map<UUID, byte[]> verified(UUID ownerId, Predicate<PersonRepository.PersonRow> role) {
        Map<UUID, byte[]> verified = new HashMap<>();
        for (PersonRepository.PersonRow person : persons.findByOwner(ownerId)) {
            if (role.test(person) && "VERIFIED".equals(person.keyStatus())) {
                verified.put(person.id(), person.currentKey());
            }
        }
        return verified;
    }

    /** One person as the readiness of the activation sees them. */
    public record PersonStatus(UUID id, boolean trustedPerson, boolean recipient, boolean accepted, String keyStatus) {
    }

    public List<PersonStatus> persons(UUID ownerId) {
        return persons.findByOwner(ownerId).stream()
                .map(person -> new PersonStatus(person.id(), person.trustedPerson(), person.recipient(),
                        "ACCEPTED".equals(person.invitation()), person.keyStatus()))
                .toList();
    }

    /**
     * A person who accepted, with their Telegram account and key, for the messages and the confirmations of the
     * activation. {@code phone} is the number the owner typed, for an SMS when Telegram does not take a message.
     */
    public record Contact(UUID ownerId, UUID personId, boolean trustedPerson, boolean recipient, long telegramUserId,
            @Nullable String phone, @Nullable String language, String keyStatus, byte @Nullable [] currentKey) {
    }

    /** The name the owner typed; null when it was deleted, or when the owner has no such person. */
    public @Nullable String name(UUID ownerId, UUID personId) {
        return persons.find(ownerId, personId).map(PersonRepository.PersonRow::name).orElse(null);
    }

    /** The owner's persons who accepted. */
    public List<Contact> contacts(UUID ownerId) {
        return persons.acceptedContacts(ownerId).stream().map(TrustNetwork::contact).toList();
    }

    /** Every owner's person bound to this Telegram user who accepted: one per owner. */
    public List<Contact> contactsOf(long telegramUserId) {
        return persons.acceptedContactsOf(telegramUserId).stream().map(TrustNetwork::contact).toList();
    }

    private static Contact contact(PersonRepository.AcceptedContact row) {
        PersonRepository.PersonRow person = row.person();
        return new Contact(person.ownerId(), person.id(), person.trustedPerson(), person.recipient(),
                row.telegramUserId(), person.phone(), row.language(), person.keyStatus(), person.currentKey());
    }

    /**
     * Whether every ID is a person of the owner with the role RECIPIENT who can still receive: someone who declined
     * is accepted only among {@code current}, the recipients that the capsule already has.
     */
    public boolean areRecipients(UUID ownerId, Set<UUID> personIds, Collection<UUID> current) {
        Set<UUID> recipients = persons.findByOwner(ownerId).stream()
                .filter(person -> person.recipient() && (!person.gone() || current.contains(person.id())))
                .map(PersonRepository.PersonRow::id).collect(Collectors.toSet());
        return recipients.containsAll(personIds);
    }
}
