package kz.dlp.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Sends through the SMTP server of {@code spring.mail}: Mailpit on the development machine. */
@Component
class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);

    private final JavaMailSender mail;
    private final TaskExecutor executor;
    private final String from;

    SmtpEmailSender(JavaMailSender mail, @Qualifier("applicationTaskExecutor") TaskExecutor executor,
            @Value("${dl.mail.from}") String from) {
        this.mail = mail;
        this.executor = executor;
        this.from = from;
    }

    @Override
    public void sendAfterCommit(EmailMessage message) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executor.execute(() -> send(message));
                }
            });
        } else {
            executor.execute(() -> send(message));
        }
    }

    @Override
    public boolean sendNow(EmailMessage message) {
        return send(message);
    }

    private boolean send(EmailMessage message) {
        SimpleMailMessage email = new SimpleMailMessage();
        email.setFrom(from);
        email.setTo(message.to());
        email.setSubject(message.subject());
        email.setText(message.text());
        try {
            mail.send(email);
            return true;
        } catch (RuntimeException failed) {
            // Neither the address nor the text: both are personal data, and the text may hold a link with a token.
            log.warn("An email was not sent: {}", failed.getClass().getSimpleName());
            return false;
        }
    }
}
