package kz.dlp.telegram;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import kz.dlp.notifications.MessageQueue;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

/** Waits until the queue of messages is empty; what must not be sent is then really not sent. */
final class Settled {

    private Settled() {
    }

    static void await(MessageQueue messages) {
        for (int i = 0; i < 1_000 && messages.pending() > 0; i++) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        }
        if (messages.pending() > 0) {
            throw new IllegalStateException("messages are still waiting");
        }
    }
}

/** Records the messages of both bots and the emails instead of sending them. */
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

    @Bean
    @Primary
    RecordingSmsTransport recordingSmsTransport() {
        return new RecordingSmsTransport();
    }

    /** The SMS emulator bot's messages, in order; Telegram accepts every one, unless told to fail. */
    static class RecordingSmsTransport implements SmsEmulatorTransport {

        final List<SendMessage> sent = new CopyOnWriteArrayList<>();
        /** Every call fails with an exception. */
        volatile boolean failing;
        /** What the emulator bot answers instead of accepting. */
        volatile @Nullable DeliveryResult answer;
        /** While set, every message waits for it, as when the network is slow. */
        volatile @Nullable CountDownLatch gate;
        /** The next call never returns a result, as when the server stops while it sends. */
        volatile boolean stopping;

        @Override
        public DeliveryResult send(SendMessage message) {
            DeliveryResult result = answer;
            CountDownLatch slow = gate;
            sent.add(message);
            if (stopping) {
                stopping = false;
                throw new Error("the server stopped");
            }
            if (slow != null) {
                try {
                    slow.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    throw new IllegalStateException(interrupted);
                }
            }
            if (failing) {
                throw new IllegalStateException("a failure of the emulator bot");
            }
            return result == null ? DeliveryResult.accepted("sms-" + sent.size()) : result;
        }
    }

    /** The bot's messages, in order. */
    static class RecordingGateway implements TelegramGateway {

        final List<SendMessage> sent = new CopyOnWriteArrayList<>();
        final List<AnswerCallbackQuery> answers = new CopyOnWriteArrayList<>();
        /** When false, Telegram refuses every message, as when the bot is blocked. */
        volatile boolean accepting = true;
        /** What Telegram answers instead of accepting. */
        volatile @Nullable DeliveryResult answer;
        /** While set, every message waits for it, as when Telegram is slow. */
        volatile @Nullable CountDownLatch gate;
        /** The call for this chat fails with an exception. */
        volatile @Nullable String failingChat;

        @Override
        public DeliveryResult send(SendMessage message) {
            sent.add(message);
            CountDownLatch slow = gate;
            if (slow != null) {
                try {
                    slow.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    throw new IllegalStateException(interrupted);
                }
            }
            if (message.getChatId().equals(failingChat)) {
                throw new IllegalStateException("a failure of this chat");
            }
            DeliveryResult other = answer;
            return other != null ? other : accepting ? DeliveryResult.accepted("telegram-" + sent.size())
                    : DeliveryResult.permanentFailure(DeliveryResult.Category.BLOCKED);
        }

        List<SendMessage> to(long telegramUserId) {
            return sent.stream().filter(message -> message.getChatId().equals(Long.toString(telegramUserId))).toList();
        }

        @Override
        public void answer(AnswerCallbackQuery answer) {
            answers.add(answer);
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

        @Override
        public DeliveryResult sendNow(EmailMessage message) {
            sent.add(message);
            DeliveryResult other = answer;
            return other != null ? other : accepting ? DeliveryResult.accepted("email-" + sent.size())
                    : DeliveryResult.permanentFailure(DeliveryResult.Category.REJECTED);
        }

        /** When false, the mail server refuses every email sent now. */
        volatile boolean accepting = true;
        /** What the mail server answers instead of accepting. */
        volatile @Nullable DeliveryResult answer;

        List<EmailMessage> to(String email) {
            return sent.stream().filter(message -> message.to().equals(email)).toList();
        }
    }
}
