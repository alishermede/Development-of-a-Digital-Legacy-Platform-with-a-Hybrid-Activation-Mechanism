package kz.dlp.notifications;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One message on one channel, as stored in {@code delivery}. */
record Delivery(UUID id, Message message, Channel channel, Status status, int attempts, Instant createdAt,
        @Nullable Instant firstAttemptAt, @Nullable Instant nextAttemptAt, boolean sending,
        byte @Nullable [] payload) {

    enum Status {
        PENDING,
        ACCEPTED,
        FAILED,
        DROPPED
    }

    /** Whether an attempt is running now; after its time limit it counts as interrupted. */
    boolean running(Instant now) {
        return sending && nextAttemptAt != null && nextAttemptAt.isAfter(now);
    }

    Delivery with(Status newStatus, @Nullable Instant next, byte @Nullable [] newPayload) {
        return new Delivery(id, message, channel, newStatus, attempts, createdAt, firstAttemptAt, next, false,
                newPayload);
    }
}
