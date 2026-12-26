package kz.dlp.activation;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import kz.dlp.notifications.SmsGateway;
import kz.dlp.notifications.TelegramMessenger;
import kz.dlp.shared.clock.SecurityClock;

/**
 * Test doubles for Telegram, SMS and email in one: every message is recorded with its time, and a channel refuses the
 * messages to an address in {@link #outage}.
 */
final class RecordedChannels implements TelegramMessenger, SmsGateway, EmailSender {

    /** One message; {@code to} is a Telegram user ID, a phone or an email address. */
    record Message(Instant at, String channel, String to, String text, boolean accepted) {
    }

    /** Addresses that no message reaches. */
    final Set<String> outage = ConcurrentHashMap.newKeySet();
    /** Off for thousands of owners at once, whose messages nobody reads. */
    volatile boolean recording = true;

    private final List<Message> messages = new CopyOnWriteArrayList<>();
    private final SecurityClock clock;

    RecordedChannels(SecurityClock clock) {
        this.clock = clock;
    }

    List<Message> to(String address) {
        return messages.stream().filter(message -> message.to().equals(address)).toList();
    }

    private boolean deliver(String channel, String to, String text) {
        boolean accepted = !outage.contains(to);
        if (recording) {
            messages.add(new Message(clock.now(), channel, to, text, accepted));
        }
        return accepted;
    }

    @Override
    public boolean send(long telegramUserId, String text) {
        return deliver("TELEGRAM", Long.toString(telegramUserId), text);
    }

    @Override
    public boolean sendWithButton(long telegramUserId, String text, String buttonText, String callbackData) {
        return deliver("TELEGRAM", Long.toString(telegramUserId), text);
    }

    @Override
    public boolean sendWithAppButton(long telegramUserId, String text, String buttonText, String url) {
        return deliver("TELEGRAM", Long.toString(telegramUserId), text);
    }

    @Override
    public boolean send(String phone, String text) {
        return deliver("SMS", phone, text);
    }

    @Override
    public void sendAfterCommit(EmailMessage message) {
        deliver("EMAIL", message.to(), message.text());
    }

    @Override
    public boolean sendNow(EmailMessage message) {
        return deliver("EMAIL", message.to(), message.text());
    }
}
