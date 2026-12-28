package kz.dlp.trust;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.dlp.contract.api.PersonsApi;
import kz.dlp.contract.model.InvitationCreated;
import kz.dlp.contract.model.KeyStatus;
import kz.dlp.contract.model.Person;
import kz.dlp.contract.model.PersonCreate;
import kz.dlp.contract.model.PersonUpdate;
import kz.dlp.contract.model.PublicKeyRequest;
import kz.dlp.contract.model.Role;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.SafetyCodes;
import kz.dlp.shared.security.CurrentOwner;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** The person operations of the contract. */
@RestController
class PersonsController implements PersonsApi {

    private final Persons persons;
    private final InvitationSms sms;
    private final SecurityClock clock;

    PersonsController(Persons persons, InvitationSms sms, SecurityClock clock) {
        this.persons = persons;
        this.sms = sms;
        this.clock = clock;
    }

    @Override
    public ResponseEntity<List<Person>> listPersons() {
        Instant now = clock.now();
        Map<UUID, Outbox.Progress> progress = sms.progress(CurrentOwner.id());
        return ResponseEntity.ok(persons.list(CurrentOwner.id()).stream()
                .map(person -> person(person, now, progress.get(person.id()))).toList());
    }

    @Override
    public ResponseEntity<InvitationCreated> createPerson(PersonCreate body) {
        Persons.Invitation invitation = persons.create(CurrentOwner.id(), body.getName(), body.getPhone(),
                body.getRoles().contains(Role.TRUSTED_PERSON), body.getRoles().contains(Role.RECIPIENT));
        return ResponseEntity.status(HttpStatus.CREATED).body(created(invitation));
    }

    @Override
    public ResponseEntity<Person> updatePerson(UUID personId, PersonUpdate body) {
        @Nullable Set<Role> roles = body.getRoles();
        PersonRepository.PersonRow person = persons.update(CurrentOwner.id(), personId, body.getName(),
                roles == null ? null : roles.contains(Role.TRUSTED_PERSON),
                roles == null ? null : roles.contains(Role.RECIPIENT));
        return ResponseEntity.ok(person(person, clock.now(),
                sms.progress(CurrentOwner.id()).get(person.id())));
    }

    @Override
    public ResponseEntity<Void> deletePerson(UUID personId) {
        persons.delete(CurrentOwner.id(), personId);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<InvitationCreated> resendInvitation(UUID personId) {
        Persons.Invitation invitation = persons.resend(CurrentOwner.id(), personId);
        return ResponseEntity.status(HttpStatus.CREATED).body(created(invitation));
    }

    @Override
    public ResponseEntity<Void> verifyPersonKey(UUID personId, PublicKeyRequest body) {
        persons.verifyKey(CurrentOwner.id(), personId, body.getPublicKey());
        return ResponseEntity.noContent().build();
    }

    // The transaction of the invitation has committed, so the SMS never carries a link that does not exist yet.
    private InvitationCreated created(Persons.Invitation invitation) {
        return new InvitationCreated(invitation.personId(), invitation.botLink(), sms.send(invitation),
                OffsetDateTime.ofInstant(invitation.expiresAt(), ZoneOffset.UTC));
    }

    static Person person(PersonRepository.PersonRow row, Instant now, Outbox.@Nullable Progress invitationSms) {
        List<Role> roles = new ArrayList<>();
        if (row.trustedPerson()) {
            roles.add(Role.TRUSTED_PERSON);
        }
        if (row.recipient()) {
            roles.add(Role.RECIPIENT);
        }
        Person person = new Person(row.id(), roles, Person.InvitationEnum.fromValue(row.invitationStatus(now)),
                KeyStatus.fromValue(row.keyStatus()));
        person.setName(row.name());
        if (invitationSms != null && person.getInvitation() == Person.InvitationEnum.SENT) {
            person.setInvitationSms(Person.InvitationSmsEnum.fromValue(invitationSms.name()));
        }
        if (row.phone() != null) {
            person.setPhoneMasked(masked(row.phone()));
        }
        if (row.currentKey() != null && !row.keyLost()) {
            person.setPublicKey(row.currentKey());
            person.setSafetyCode(SafetyCodes.of(row.currentKey()));
        }
        return person;
    }

    /** {@code +77010000000} as {@code +7 701 *** ** 00}: enough to recognise the person, not to call them. */
    static String masked(String phone) {
        return phone.substring(0, 2) + " " + phone.substring(2, 5) + " *** ** " + phone.substring(10);
    }
}
