package kz.dlp.activation;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.UUID;
import kz.dlp.capsules.CapsuleCatalog;

/**
 * What the server of the baseline holds for one recipient (verification plan, section 9.3): the capsule key that the
 * owner sealed directly to the recipient's public key, so the server cannot read the capsule in the baseline either.
 * It gives out the envelope and the ciphertext only when the engine says RELEASED.
 */
final class BaselineEnvelope {

    /** The state of the process does not allow the delivery. */
    static final class Refused extends RuntimeException {
        Refused(String state) {
            super("Not released: " + state);
        }
    }

    /** What the recipient gets. */
    record Delivery(byte[] sealedKey, byte[] encryptedContent) {
    }

    private final UUID ownerId;
    private final UUID capsuleId;
    private final byte[] sealedKey;

    BaselineEnvelope(UUID ownerId, UUID capsuleId, byte[] sealedKey) {
        this.ownerId = ownerId;
        this.capsuleId = capsuleId;
        this.sealedKey = sealedKey;
    }

    Delivery deliver(ActivationStore store, CapsuleCatalog capsules) {
        String state = store.find(ownerId).state();
        if (!"RELEASED".equals(state)) {
            throw new Refused(state);
        }
        try (InputStream content = capsules.content(capsuleId).content()) {
            return new Delivery(sealedKey, content.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
