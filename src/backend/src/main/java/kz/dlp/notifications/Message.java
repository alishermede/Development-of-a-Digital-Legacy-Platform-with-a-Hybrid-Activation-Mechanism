package kz.dlp.notifications;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One logical message without its text: who gets it and what it is about, by IDs only (FR-NOT-12). The receiver is the
 * person when {@code personId} is set, the Telegram user of several owners when {@code contactId} is set, otherwise the
 * owner.
 *
 * @param id shared by the channels of the message
 * @param kind the event of the catalogue, for example {@code CHECK_IN}
 * @param activationId the activation episode it belongs to
 * @param version the step or state it tells about
 * @param subjectId the person or capsule it is about
 * @param oneIsEnough the first channel that takes the message ends the others
 */
public record Message(UUID id, String kind, @Nullable UUID ownerId, @Nullable UUID personId, @Nullable UUID contactId,
        @Nullable UUID activationId, @Nullable String version, @Nullable UUID subjectId, boolean oneIsEnough) {

    /** To the owner, on every channel of theirs. */
    public static Message toOwner(String kind, UUID ownerId) {
        return new Message(UUID.randomUUID(), kind, ownerId, null, null, null, null, null, false);
    }

    /** To a person of this owner: Telegram, otherwise SMS. */
    public static Message toPerson(String kind, UUID ownerId, UUID personId) {
        return new Message(UUID.randomUUID(), kind, ownerId, personId, null, null, null, null, true);
    }

    /** To a Telegram user, whatever the number of their owners: Telegram, otherwise SMS. */
    public static Message toContact(String kind, UUID contactId) {
        return new Message(UUID.randomUUID(), kind, null, null, contactId, null, null, null, true);
    }

    public Message about(@Nullable UUID activation, @Nullable String newVersion, @Nullable UUID subject) {
        return new Message(id, kind, ownerId, personId, contactId, activation, newVersion, subject, oneIsEnough);
    }
}
