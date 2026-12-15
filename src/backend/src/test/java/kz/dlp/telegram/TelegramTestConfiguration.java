package kz.dlp.telegram;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

/** Records the bot's messages and the emails instead of sending them. */
@TestConfiguration(proxyBeanMethods = false)
class TelegramTestConfiguration {

    @Bean
    @Primary
    RecordingGateway recordingGateway() {
        return new RecordingGateway();
    }

    @Bean
    @Primary
    RecordingEmailSender recordingEmailSender() {
        return new RecordingEmailSender();
    }

    /** The bot's messages, in order. */
    static class RecordingGateway implements TelegramGateway {

        final List<SendMessage> sent = new CopyOnWriteArrayList<>();

        @Override
        public void send(SendMessage message) {
            sent.add(message);
        }
    }

    /** Emails, recorded when the transaction commits, as the real sender hands them over. */
    static class RecordingEmailSender implements EmailSender {

        final List<EmailMessage> sent = new CopyOnWriteArrayList<>();

        @Override
        public void sendAfterCommit(EmailMessage message) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sent.add(message);
                    }
                });
            } else {
                sent.add(message);
            }
        }

        List<EmailMessage> to(String email) {
            return sent.stream().filter(message -> message.to().equals(email)).toList();
        }
    }
}
