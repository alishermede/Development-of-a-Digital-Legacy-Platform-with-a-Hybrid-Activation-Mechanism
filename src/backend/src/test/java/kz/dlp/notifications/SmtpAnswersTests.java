package kz.dlp.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.net.SocketTimeoutException;
import java.util.Map;
import kz.dlp.notifications.DeliveryResult.Category;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;

/** Which failures of the mail server are worth another attempt (section 13.3). */
class SmtpAnswersTests {

    @Test
    void anAddressTheServerRefusesForGoodIsNotTriedAgain() throws Exception {
        assertThat(SmtpAnswers.failure(sending(refused(550))))
                .isEqualTo(DeliveryResult.permanentFailure(Category.REJECTED));
        assertThat(SmtpAnswers.failure(new AddressException("bad")))
                .isEqualTo(DeliveryResult.permanentFailure(Category.REJECTED));
    }

    @Test
    void everythingElseMayWorkLater() throws Exception {
        assertThat(SmtpAnswers.failure(sending(refused(451))))
                .isEqualTo(DeliveryResult.transientFailure(Category.PROVIDER_ERROR));
        assertThat(SmtpAnswers.failure(new MailAuthenticationException("no")))
                .isEqualTo(DeliveryResult.transientFailure(Category.NOT_CONFIGURED));
        assertThat(SmtpAnswers.failure(sending(new MessagingException("slow", new SocketTimeoutException()))))
                .isEqualTo(DeliveryResult.transientFailure(Category.TIMEOUT));
        assertThat(SmtpAnswers.failure(new MailSendException("no connection")))
                .isEqualTo(DeliveryResult.transientFailure(Category.NETWORK));
    }

    private static MailSendException sending(Exception cause) {
        return new MailSendException(Map.of("message", cause));
    }

    private static MessagingException refused(int code) throws Exception {
        return new MessagingException("not sent", new SMTPAddressFailedException(new InternetAddress("a@example.kz"),
                "RCPT TO:<a@example.kz>", code, "no"));
    }
}
