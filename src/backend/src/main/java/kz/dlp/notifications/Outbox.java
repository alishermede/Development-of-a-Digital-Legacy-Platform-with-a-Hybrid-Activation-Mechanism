package kz.dlp.notifications;

import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Messages, their attempts and their retries (FR-NOT-12, NFR-REL-02; docs/13, 13.3). A message that still has to be sent
 * is a row written in the transaction of its event, so a restart loses nothing. After a transient failure a channel gets
 * three more attempts, 1, 5 and 15 minutes after the first one by the real clock; a permanent failure gets none.
 *
 * <p>An attempt of the worker is two short transactions with the sending between them. The first takes the delivery
 * and writes the attempt, so no two workers send the same one; the second writes the result under the owner lock. An
 * attempt without a result, because the server stopped, is over after {@link #INTERRUPTED_AFTER}; the next one may
 * then repeat a message that did arrive.
 */
@Service
public class Outbox {

    /** Times of the attempts after the first one. */
    static final List<Duration> SCHEDULE = List.of(Duration.ZERO, Duration.ofMinutes(1), Duration.ofMinutes(5),
            Duration.ofMinutes(15));
    /** Retries that are due together after an outage of this server still have a pause between them. */
    static final Duration MIN_PAUSE = Duration.ofMinutes(1);
    /** A provider that asks to wait longer is not waited for. */
    static final Duration MAX_WAIT = Duration.ofHours(24);
    /** Longer than the time limits of every channel together. */
    static final Duration INTERRUPTED_AFTER = Duration.ofMinutes(3);
    /** Whoever stored a message sends it; if that did not happen, the worker does after this time. */
    static final Duration HELD = Duration.ofMinutes(1);
    /** Deliveries of one run of the worker. */
    static final int MAX_PER_RUN = 200;

    private static final Logger LOG = LoggerFactory.getLogger(Outbox.class);

    /** What the first attempts gave; {@code retrying}: at least one channel will be tried again. */
    public record Sent(List<Attempt> attempts, boolean retrying) {

        public boolean accepted() {
            return attempts.stream().anyMatch(Attempt::accepted);
        }
    }

    public record Attempt(Channel channel, boolean accepted) {
    }

    /** What the owner sees of the last message of a kind to a person. */
    public enum Progress {
        ACCEPTED,
        RETRYING,
        FAILED
    }

    /** {@code named}: the time in the text, for a message with {@link DeliveryListener#fresh} texts. */
    private record Claimed(Delivery delivery, String address, Content content, @Nullable Instant named) {
    }

    private final DeliveryStore store;
    private final Addresses addresses;
    private final PayloadCipher cipher;
    private final EmailSender email;
    private final TelegramMessenger telegram;
    private final SmsGateway sms;
    private final MessageQueue queue;
    // Resolved late: the listeners use this class.
    private final ObjectProvider<DeliveryListener> listeners;
    private final OwnerLock ownerLock;
    private final TransactionTemplate transaction;
    private final SecurityClock clock;

    Outbox(DeliveryStore store, Addresses addresses, PayloadCipher cipher, EmailSender email,
            TelegramMessenger telegram, SmsGateway sms, MessageQueue queue, ObjectProvider<DeliveryListener> listeners,
            OwnerLock ownerLock, TransactionTemplate transaction, SecurityClock clock) {
        this.store = store;
        this.addresses = addresses;
        this.cipher = cipher;
        this.email = email;
        this.telegram = telegram;
        this.sms = sms;
        this.queue = queue;
        this.listeners = listeners;
        this.ownerLock = ownerLock;
        this.transaction = transaction;
        this.clock = clock;
    }

    /**
     * The first attempt inside the caller's transaction, for a step whose state depends on the result. The caller holds
     * the owner lock and writes the history. The attempts, and what is still to be sent, are stored in the same
     * transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Sent sendNow(Message message, List<Content> contents) {
        store.dropOlder(message);
        List<Attempt> attempts = new ArrayList<>();
        boolean retrying = false;
        for (Content content : contents) {
            Instant now = clock.now();
            String address = addresses.of(message, content.channel());
            DeliveryResult result = address == null
                    ? DeliveryResult.permanentFailure(DeliveryResult.Category.NO_ADDRESS) : give(address, content);
            UUID id = UUID.randomUUID();
            Delivery first = new Delivery(id, message, content.channel(), Delivery.Status.PENDING, 1, now, now, now,
                    false, cipher.encrypt(id, content));
            Delivery next = after(first, result, now);
            store.insert(next);
            store.attempt(id, 1, now, now, result.outcome().name(), result);
            attempts.add(new Attempt(content.channel(), result.accepted()));
            retrying |= next.status() == Delivery.Status.PENDING;
            if (result.accepted() && message.oneIsEnough()) {
                store.dropOtherChannels(next);
                retrying = false;
                break;
            }
        }
        return new Sent(attempts, retrying);
    }

    /**
     * Stores a message in the current transaction, or in one of its own; the caller then calls {@link #send} after the
     * commit.
     */
    @Transactional
    public void store(Message message, List<Content> contents) {
        store.dropOlder(message);
        Instant now = clock.now();
        for (Content content : contents) {
            UUID id = UUID.randomUUID();
            store.insert(new Delivery(id, message, content.channel(), Delivery.Status.PENDING, 0, now, null,
                    now.plus(HELD), false, cipher.encrypt(id, content)));
        }
    }

    /** Stores a message and sends it after the commit, off the request; independent channels do not wait. */
    @Transactional
    public void enqueue(Message message, List<Content> contents) {
        store(message, contents);
        if (message.oneIsEnough()) {
            queue.sendAfterCommit(() -> send(message.id()));
        } else {
            store.ofMessage(message.id()).forEach(delivery -> queue.sendAfterCommit(() -> attempt(delivery.id(), true)));
        }
    }

    /** The first attempts of a stored message, one channel after the other; true when a channel took it. */
    public boolean send(UUID messageId) {
        boolean accepted = false;
        for (Delivery delivery : store.ofMessage(messageId)) {
            accepted |= attempt(delivery.id(), true);
        }
        return accepted;
    }

    /**
     * One attempt without retries to an address that is not the owner's yet: a code the owner waits for and can ask for
     * again. No text is stored.
     */
    public boolean sendOnce(Message message, Content content, String address) {
        Instant now = clock.now();
        DeliveryResult result = give(address, content);
        transaction.executeWithoutResult(status -> {
            UUID ownerId = message.ownerId();
            if (ownerId == null || !store.ownerExists(ownerId)) {
                return;
            }
            UUID id = UUID.randomUUID();
            store.insert(new Delivery(id, message, content.channel(),
                    result.accepted() ? Delivery.Status.ACCEPTED : Delivery.Status.FAILED, 1, now, now, null, false,
                    null));
            store.attempt(id, 1, now, now, result.outcome().name(), result);
        });
        return result.accepted();
    }

    /** The worker: every attempt of this channel that is due, each at most once in a run. */
    public void sendDue(Channel channel) {
        for (UUID id : store.due(channel, clock.now(), MAX_PER_RUN)) {
            try {
                attempt(id, false);
            } catch (RuntimeException failed) {
                // The next run tries again; no value of the message goes into the log (NFR-SEC-07).
                LOG.error("A delivery failed: {}", failed.getClass().getName());
            }
        }
    }

    /** These messages of the owner have lost their meaning; their texts are deleted at once. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void drop(UUID ownerId, String... kinds) {
        store.drop(ownerId, null, List.of(kinds));
    }

    /** The same for the messages to one person. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void dropTo(UUID ownerId, UUID personId, String... kinds) {
        store.drop(ownerId, personId, List.of(kinds));
    }

    /** Whether no channel will try this message again. */
    public boolean over(UUID messageId) {
        return store.ofMessage(messageId).stream()
                .noneMatch(delivery -> delivery.status() == Delivery.Status.PENDING);
    }

    /** How the last message of this kind to each person of the owner went; without those that were dropped. */
    public Map<UUID, Progress> progress(String kind, UUID ownerId) {
        return store.newest(kind, ownerId).entrySet().stream()
                .filter(entry -> entry.getValue() != Delivery.Status.DROPPED)
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> switch (entry.getValue()) {
                    case ACCEPTED -> Progress.ACCEPTED;
                    case PENDING -> Progress.RETRYING;
                    default -> Progress.FAILED;
                }));
    }

    private boolean attempt(UUID deliveryId, boolean first) {
        AtomicReference<Message> ended = new AtomicReference<>();
        Claimed claimed = transaction.execute(status -> claim(deliveryId, first, ended).orElse(null));
        if (claimed == null) {
            // In a transaction of its own: the owner lock always comes before the row of a delivery.
            Message message = ended.get();
            if (message != null) {
                transaction.executeWithoutResult(status -> {
                    lockOwner(message);
                    listener(message).failed(message);
                });
            }
            return false;
        }
        DeliveryResult result = give(claimed.address(), claimed.content());
        transaction.executeWithoutResult(status -> finish(claimed.delivery(), result, claimed.named()));
        return result.accepted();
    }

    // Takes the delivery for one attempt. "first" may take a new message before the worker would. "ended" gets the
    // message when the delivery fails here, without an attempt.
    private Optional<Claimed> claim(UUID deliveryId, boolean first, AtomicReference<Message> ended) {
        store.lockMessage(deliveryId);
        Delivery delivery = store.lock(deliveryId).orElse(null);
        Instant now = clock.now();
        if (delivery == null || delivery.status() != Delivery.Status.PENDING || delivery.running(now)
                || (first ? delivery.attempts() > 0 : delivery.nextAttemptAt().isAfter(now))) {
            return Optional.empty();
        }
        Message message = delivery.message();
        if (message.oneIsEnough()) {
            for (Delivery other : store.ofMessage(message.id())) {
                // An SMS replaces a Telegram message only after its first attempt, and never while one is running.
                if (other.running(now) || (other.channel() == Channel.TELEGRAM
                        && delivery.channel() != Channel.TELEGRAM && other.status() == Delivery.Status.PENDING
                        && other.attempts() == 0)) {
                    return Optional.empty();
                }
            }
        }
        if (delivery.sending()) {
            store.interrupted(deliveryId, delivery.attempts());
            if (delivery.attempts() == SCHEDULE.size()) {
                store.update(delivery.with(Delivery.Status.FAILED, null, null));
                logExhausted(delivery);
                ended.set(message);
                return Optional.empty();
            }
        }
        String address = addresses.of(message, delivery.channel());
        Duration useful = listener(message).usefulFor(message);
        boolean tooOld = useful != null && delivery.createdAt().plus(useful).isBefore(now);
        if (address == null || tooOld || !listener(message).wanted(message)) {
            store.update(delivery.with(Delivery.Status.DROPPED, null, null));
            return Optional.empty();
        }
        Content content;
        try {
            content = cipher.decrypt(deliveryId, delivery.payload());
        } catch (GeneralSecurityException changed) {
            LOG.error("A stored message cannot be read: was DL_SERVER_SECRET changed, or the server updated?");
            store.update(delivery.with(Delivery.Status.FAILED, null, null));
            // The records say why no attempt is left; the history has no line, because nothing was sent.
            DeliveryResult unreadable = DeliveryResult.permanentFailure(DeliveryResult.Category.UNREADABLE);
            store.attempt(deliveryId, delivery.attempts() + 1, now, now, unreadable.outcome().name(), unreadable);
            ended.set(message);
            return Optional.empty();
        }
        DeliveryListener.Fresh fresh = listener(message).fresh(message);
        if (fresh != null) {
            if (store.ofMessage(message.id()).stream().anyMatch(other -> other.running(now))) {
                // The result of the other channel decides which time this one names.
                return Optional.empty();
            }
            content = fresh.contents().stream().filter(one -> one.channel() == delivery.channel()).findFirst()
                    .orElse(content);
        }
        Delivery running = new Delivery(deliveryId, message, delivery.channel(), Delivery.Status.PENDING,
                delivery.attempts() + 1, delivery.createdAt(),
                delivery.firstAttemptAt() == null ? now : delivery.firstAttemptAt(), now.plus(INTERRUPTED_AFTER), true,
                delivery.payload());
        store.update(running);
        store.attempt(deliveryId, running.attempts(),
                delivery.attempts() == 0 ? delivery.createdAt() : delivery.nextAttemptAt(), now, "STARTED", null);
        return Optional.of(new Claimed(running, address, content, fresh == null ? null : fresh.named()));
    }

    // Under the owner lock, read again: the message may have been dropped, or its receiver deleted, during the sending.
    private void finish(Delivery sent, DeliveryResult result, @Nullable Instant named) {
        Message message = sent.message();
        lockOwner(message);
        Delivery delivery = store.lock(sent.id()).orElse(null);
        if (delivery == null) {
            return;
        }
        store.finishAttempt(sent.id(), sent.attempts(), result);
        DeliveryListener listener = listener(message);
        listener.attempted(message, sent.channel(), sent.attempts(), result.accepted());
        if (delivery.status() != Delivery.Status.PENDING || delivery.attempts() != sent.attempts()) {
            // A result of an old step: it is in the history and changes nothing (NR-05).
            return;
        }
        Delivery next = after(delivery, result, clock.now());
        store.update(next);
        if (result.accepted()) {
            if (message.oneIsEnough()) {
                store.dropOtherChannels(delivery);
            }
            if (named == null) {
                listener.accepted(message);
            } else {
                listener.accepted(message, named);
            }
        } else if (next.status() == Delivery.Status.FAILED) {
            listener.failed(message);
        }
    }

    private void lockOwner(Message message) {
        if (message.ownerId() != null) {
            ownerLock.lockAll(List.of(message.ownerId()));
        }
    }

    // The delivery after this result: the payload goes as soon as no attempt is left.
    private Delivery after(Delivery delivery, DeliveryResult result, Instant now) {
        if (result.accepted()) {
            return delivery.with(Delivery.Status.ACCEPTED, null, null);
        }
        if (result.outcome() == DeliveryResult.Outcome.PERMANENT) {
            return delivery.with(Delivery.Status.FAILED, null, null);
        }
        if (delivery.attempts() == SCHEDULE.size()) {
            logExhausted(delivery);
            return delivery.with(Delivery.Status.FAILED, null, null);
        }
        Instant planned = delivery.firstAttemptAt().plus(SCHEDULE.get(delivery.attempts()));
        Duration asked = result.retryAfter() == null ? Duration.ZERO : result.retryAfter();
        if (asked.compareTo(MAX_WAIT) > 0) {
            return delivery.with(Delivery.Status.FAILED, null, null);
        }
        // While an attempt runs, nextAttemptAt is its time limit, so this is the time it started.
        Instant started = delivery.sending() ? delivery.nextAttemptAt().minus(INTERRUPTED_AFTER)
                : delivery.firstAttemptAt();
        return delivery.with(Delivery.Status.PENDING, max(max(planned, started.plus(MIN_PAUSE)), now.plus(asked)),
                delivery.payload());
    }

    // Never throws: the gateways turn every failure into a result, and anything else is a failure of this server.
    private DeliveryResult give(String address, Content content) {
        try {
            return switch (content.channel()) {
                case EMAIL -> email.sendNow(new EmailMessage(address, String.valueOf(content.subject()), content.text()));
                case TELEGRAM -> telegram(Long.parseLong(address), content);
                case SMS -> sms.send(address, content.text());
            };
        } catch (RuntimeException failed) {
            LOG.error("A message was not sent: {}", failed.getClass().getName());
            return DeliveryResult.transientFailure(DeliveryResult.Category.INTERNAL);
        }
    }

    private DeliveryResult telegram(long user, Content content) {
        if (content.button() != null && content.callbackData() != null) {
            return telegram.sendWithButton(user, content.text(), content.button(), content.callbackData());
        }
        if (content.button() != null && content.appUrl() != null) {
            return telegram.sendWithAppButton(user, content.text(), content.button(), content.appUrl());
        }
        return telegram.send(user, content.text());
    }

    private DeliveryListener listener(Message message) {
        return listeners.stream().filter(listener -> listener.handles(message.kind())).findFirst()
                .orElseThrow(() -> new IllegalStateException("No module handles " + message.kind()));
    }

    // For the operator (section 13.6): what and where, never to whom.
    private static void logExhausted(Delivery delivery) {
        LOG.warn("No attempt is left: {} by {}", delivery.message().kind(), delivery.channel());
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}
