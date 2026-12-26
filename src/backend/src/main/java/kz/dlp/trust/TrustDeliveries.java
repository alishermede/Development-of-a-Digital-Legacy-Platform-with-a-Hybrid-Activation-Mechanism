package kz.dlp.trust;

import java.util.Objects;
import java.util.Set;
import kz.dlp.notifications.DeliveryListener;
import kz.dlp.notifications.Message;
import kz.dlp.shared.clock.SecurityClock;
import org.springframework.stereotype.Component;

/**
 * The messages of the trust network as {@link kz.dlp.notifications.Outbox} sees them: which are still wanted. A delivery
 * changes nothing here, and the attempts are not in the owner's history.
 */
@Component
class TrustDeliveries implements DeliveryListener {

    /** To the invited person. */
    static final String INVITATION = "INVITATION";
    /** To a Telegram user: the regular request to check the key, and its reminder. */
    static final String KEY_CHECK = "KEY_CHECK";
    /** To the owner, about the person of {@code subjectId}. */
    static final String KEY_CHECK_FAILED = "KEY_CHECK_FAILED";
    static final String KEY_CHECK_MISSED = "KEY_CHECK_MISSED";
    static final String KEY_LOST = "KEY_LOST";
    static final String NEW_KEY = "NEW_KEY";
    static final String ROLE_DECLINED = "ROLE_DECLINED";
    static final String INVITATION_DECLINED = "INVITATION_DECLINED";

    private static final Set<String> KINDS = Set.of(INVITATION, KEY_CHECK, KEY_CHECK_FAILED, KEY_CHECK_MISSED, KEY_LOST,
            NEW_KEY, ROLE_DECLINED, INVITATION_DECLINED);

    private final PersonRepository persons;
    private final SecurityClock clock;

    TrustDeliveries(PersonRepository persons, SecurityClock clock) {
        this.persons = persons;
        this.clock = clock;
    }

    @Override
    public boolean handles(String kind) {
        return KINDS.contains(kind);
    }

    @Override
    public boolean wanted(Message message) {
        return switch (message.kind()) {
            case INVITATION -> persons.invitationOpen(Objects.requireNonNull(message.personId()), clock.now());
            case KEY_CHECK -> persons.keyCheckOpen(Objects.requireNonNull(message.contactId()));
            // The owner deleted the person meanwhile: there is nothing left to do about them.
            default -> persons.exists(Objects.requireNonNull(message.subjectId()));
        };
    }
}
