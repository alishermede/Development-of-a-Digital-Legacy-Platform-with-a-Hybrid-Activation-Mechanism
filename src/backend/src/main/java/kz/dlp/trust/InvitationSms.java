package kz.dlp.trust;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.dlp.notifications.Content;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import org.springframework.stereotype.Component;

/**
 * The SMS of an invitation (FR-INV-02): who invites, the roles, that taking part is voluntary, and the bot link. In
 * the owner's language, because the person's language is known only after they start the bot. It names no capsule
 * (FR-NOT-07). Stored in the transaction that creates the link and sent after it; the answer's {@code smsSent} says
 * whether the gateway accepted the first attempt, never that it was delivered. {@link #progress} shows the owner how
 * the retries went (section 13.1).
 */
@Component
class InvitationSms {

    private final Outbox outbox;

    InvitationSms(Outbox outbox) {
        this.outbox = outbox;
    }

    /** The first attempt, after the transaction; whether the gateway accepted it. */
    boolean send(Persons.Invitation invitation) {
        return outbox.send(invitation.smsId());
    }

    /** The last SMS to each person of the owner. */
    Map<UUID, Outbox.Progress> progress(UUID ownerId) {
        return outbox.progress(TrustDeliveries.INVITATION, ownerId);
    }

    /** Stores the SMS in the transaction of the invitation. */
    void store(UUID ownerId, Persons.Invitation invitation) {
        boolean kazakh = "kk".equals(invitation.ownerLanguage());
        String roles = kazakh
                ? invitation.trustedPerson() && invitation.recipient() ? "сенімді адам және алушы"
                        : invitation.trustedPerson() ? "сенімді адам" : "алушы"
                : invitation.trustedPerson() && invitation.recipient() ? "доверенным лицом и получателем"
                        : invitation.trustedPerson() ? "доверенным лицом" : "получателем";
        String text = kazakh
                ? "MURA: %s сізді %s болуға шақырады. Қатысу ерікті. Толығырақ Telegram-да: %s"
                        .formatted(invitation.ownerName(), roles, invitation.botLink())
                : "MURA: %s приглашает вас стать %s. Участие добровольное. Подробности в Telegram: %s"
                        .formatted(invitation.ownerName(), roles, invitation.botLink());
        Message message = Message.toPerson(TrustDeliveries.INVITATION, ownerId, invitation.personId());
        outbox.store(new Message(invitation.smsId(), message.kind(), ownerId, message.personId(), null, null, null, null,
                true), List.of(Content.sms(text)));
    }
}
