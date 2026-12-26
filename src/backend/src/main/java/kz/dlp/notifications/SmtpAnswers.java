package kz.dlp.notifications;

import jakarta.mail.internet.AddressException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;
import kz.dlp.notifications.DeliveryResult.Category;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;

/**
 * Turns a failed sending of an email into a {@link DeliveryResult}: an SMTP answer 5xx to the address or the message is
 * final (RFC 5321, 4.2.1), everything else may work later.
 */
final class SmtpAnswers {

    private SmtpAnswers() {
    }

    static DeliveryResult failure(Exception failed) {
        Deque<Throwable> open = new ArrayDeque<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        open.add(failed);
        boolean timeout = false;
        while (!open.isEmpty()) {
            Throwable next = open.poll();
            if (!seen.add(next)) {
                continue;
            }
            Integer code = code(next);
            if (code != null) {
                return code >= 500 ? DeliveryResult.permanentFailure(Category.REJECTED)
                        : DeliveryResult.transientFailure(Category.PROVIDER_ERROR);
            }
            if (next instanceof AddressException) {
                return DeliveryResult.permanentFailure(Category.REJECTED);
            }
            if (next instanceof MailAuthenticationException) {
                // Gmail also answers so for a while when there were too many logins.
                return DeliveryResult.transientFailure(Category.NOT_CONFIGURED);
            }
            timeout |= next instanceof SocketTimeoutException;
            if (next instanceof MailSendException send) {
                open.addAll(send.getFailedMessages().values());
            }
            if (next instanceof jakarta.mail.MessagingException nested && nested.getNextException() != null) {
                open.add(nested.getNextException());
            }
            if (next.getCause() != null) {
                open.add(next.getCause());
            }
        }
        return DeliveryResult.transientFailure(timeout ? Category.TIMEOUT : Category.NETWORK);
    }

    private static Integer code(Throwable failed) {
        return switch (failed) {
            case SMTPAddressFailedException address -> address.getReturnCode();
            case SMTPSenderFailedException sender -> sender.getReturnCode();
            // The code of the whole message; -1 when the server closed the connection.
            case SMTPSendFailedException message when message.getReturnCode() > 0 && message.getNextException() == null ->
                    message.getReturnCode();
            default -> null;
        };
    }
}
