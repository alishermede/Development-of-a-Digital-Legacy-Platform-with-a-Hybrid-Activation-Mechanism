package kz.dlp.notifications;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * What a channel answered to one attempt (FR-NOT-12). Accepted means that the provider took the message, never that a
 * person read it. No field holds an address, a text or a name: the values go into the database and the log.
 *
 * @param providerMessageId the ID the provider gave to an accepted message, when it gives one
 * @param category why it was not accepted
 * @param retryAfter how long the provider asked to wait, when it said so
 */
public record DeliveryResult(Outcome outcome, @Nullable String providerMessageId, @Nullable Category category,
        @Nullable Duration retryAfter) {

    public enum Outcome {
        ACCEPTED,
        /** The same message may be accepted later. */
        TRANSIENT,
        /** The same message will be refused again. */
        PERMANENT
    }

    /** The failure without details of the provider's answer. */
    public enum Category {
        /** The receiver has no address on this channel, or no phone uses this number with the SMS emulator. */
        NO_ADDRESS,
        /** The person blocked the bot or deleted the account. */
        BLOCKED,
        /** The provider refused the address or the message: an unknown chat, an invalid mailbox. */
        REJECTED,
        /** The provider asked to send less often. */
        RATE_LIMITED,
        /** An error on the provider's side. */
        PROVIDER_ERROR,
        /** No answer in time: the message may have been accepted after all. */
        TIMEOUT,
        /** The provider could not be reached. */
        NETWORK,
        /** This server has no valid access to the channel. */
        NOT_CONFIGURED,
        /** The SMS emulator dropped the message on purpose. */
        DROPPED,
        /** The stored text cannot be read any more, so nothing was sent. */
        UNREADABLE,
        /** An error of this server. */
        INTERNAL
    }

    public static DeliveryResult accepted(@Nullable String providerMessageId) {
        return new DeliveryResult(Outcome.ACCEPTED, providerMessageId, null, null);
    }

    public static DeliveryResult transientFailure(Category category) {
        return new DeliveryResult(Outcome.TRANSIENT, null, category, null);
    }

    public static DeliveryResult rateLimited(@Nullable Duration retryAfter) {
        return new DeliveryResult(Outcome.TRANSIENT, null, Category.RATE_LIMITED, retryAfter);
    }

    public static DeliveryResult permanentFailure(Category category) {
        return new DeliveryResult(Outcome.PERMANENT, null, category, null);
    }

    public boolean accepted() {
        return outcome == Outcome.ACCEPTED;
    }
}
