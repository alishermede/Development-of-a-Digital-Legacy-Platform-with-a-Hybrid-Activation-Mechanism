package kz.dlp.trust;

import kz.dlp.notifications.SmsGateway;
import org.springframework.stereotype.Component;

/**
 * The SMS of an invitation (FR-INV-02): who invites, the roles, that taking part is voluntary, and the bot link. In
 * the owner's language, because the person's language is known only after they start the bot. It names no capsule
 * (FR-NOT-07). Sent after the transaction that created the link; the answer's {@code smsSent} says whether the
 * gateway accepted it, never that it was delivered.
 */
@Component
class InvitationSms {

    private final SmsGateway sms;

    InvitationSms(SmsGateway sms) {
        this.sms = sms;
    }

    boolean send(Persons.Invitation invitation) {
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
        return sms.send(invitation.phone(), text).accepted();
    }
}
