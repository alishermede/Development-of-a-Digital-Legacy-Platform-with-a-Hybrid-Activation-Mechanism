package kz.dlp.trust;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** What other modules may ask about an owner's trusted persons and recipients. */
@Component
public class TrustNetwork {

    private final PersonRepository persons;

    TrustNetwork(PersonRepository persons) {
        this.persons = persons;
    }

    public int trustedPersonCount(UUID ownerId) {
        return (int) persons.findByOwner(ownerId).stream().filter(PersonRepository.PersonRow::trustedPerson).count();
    }

    /** IDs of the owner's trusted persons, whatever their key status. */
    public Set<UUID> trustedPersons(UUID ownerId) {
        return persons.findByOwner(ownerId).stream().filter(PersonRepository.PersonRow::trustedPerson)
                .map(PersonRepository.PersonRow::id).collect(Collectors.toSet());
    }

    /** The owner's trusted persons whose key is VERIFIED, with that key: the holders of shares (FR-CRY-17). */
    public Map<UUID, byte[]> verifiedTrustedPersons(UUID ownerId) {
        Map<UUID, byte[]> verified = new HashMap<>();
        for (PersonRepository.PersonRow person : persons.findByOwner(ownerId)) {
            if (person.trustedPerson() && "VERIFIED".equals(person.keyStatus())) {
                verified.put(person.id(), person.currentKey());
            }
        }
        return verified;
    }

    /** Whether every ID is a person of the owner with the role RECIPIENT. */
    public boolean areRecipients(UUID ownerId, Set<UUID> personIds) {
        Set<UUID> recipients = persons.findByOwner(ownerId).stream().filter(PersonRepository.PersonRow::recipient)
                .map(PersonRepository.PersonRow::id).collect(Collectors.toSet());
        return recipients.containsAll(personIds);
    }
}
