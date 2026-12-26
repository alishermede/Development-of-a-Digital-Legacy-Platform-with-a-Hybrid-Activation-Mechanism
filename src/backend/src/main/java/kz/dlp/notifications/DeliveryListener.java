package kz.dlp.notifications;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * The module that a kind of message belongs to: only it knows whether the message still makes sense and what a delivery
 * changes. {@link Outbox} calls it.
 */
public interface DeliveryListener {

    boolean handles(String kind);

    /** Asked before every attempt; after a no the message is dropped. Without locks. */
    boolean wanted(Message message);

    /**
     * How long after its creation, by the real clock, an attempt for this message may still start; null without a limit.
     * An older message is dropped.
     */
    default @Nullable Duration usefulFor(Message message) {
        return null;
    }

    /** Every finished attempt, also one of a message that was dropped meanwhile; for the history. */
    default void attempted(Message message, Channel channel, int attempt, boolean accepted) {
    }

    /**
     * A channel took a message that was not dropped meanwhile. Runs in the transaction that stores the result, under
     * the owner lock, once for every channel; not for an attempt inside the transaction of a step
     * ({@link Outbox#sendNow}), whose caller gets the result itself.
     */
    default void accepted(Message message) {
    }

    /**
     * A channel gave up a message that was not dropped meanwhile: it refused it for good, or no attempt is left. Under
     * the owner lock, once for every channel; like {@link #accepted}, not for {@link Outbox#sendNow}.
     */
    default void failed(Message message) {
    }
}
