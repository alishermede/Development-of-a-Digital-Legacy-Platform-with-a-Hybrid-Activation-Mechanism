package kz.dlp.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Without a user name no credentials are sent; with one, only over STARTTLS with a checked certificate. */
class SmtpSettingsTests {

    @Test
    void aRealServerIsUsedOnlyOverStarttlsWithACheckedCertificate() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setUsername("stand@example.com");
        sender.setPassword("app-password");

        SmtpSettings.apply(sender);

        assertThat(sender.getJavaMailProperties())
                .containsEntry("mail.smtp.auth", "true")
                .containsEntry("mail.smtp.starttls.enable", "true")
                .containsEntry("mail.smtp.starttls.required", "true")
                .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                .containsEntry("mail.smtp.timeout", SmtpSettings.TIMEOUT_MILLIS);
    }

    @Test
    void mailpitGetsNoCredentials() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setUsername("");
        sender.setPassword("");

        SmtpSettings.apply(sender);

        assertThat(sender.getUsername()).isNull();
        assertThat(sender.getPassword()).isNull();
        assertThat(sender.getJavaMailProperties()).doesNotContainKey("mail.smtp.auth")
                .containsEntry("mail.smtp.connectiontimeout", SmtpSettings.TIMEOUT_MILLIS);
    }
}
