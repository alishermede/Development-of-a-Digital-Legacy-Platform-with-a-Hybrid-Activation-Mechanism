package kz.dlp.notifications;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Encrypts the text of a message that still has to be sent: it may hold a check-in link or a name, and the database must
 * not show either. AES-256-GCM; the key is HMAC-SHA-256 of a label of its own under the server secret
 * ({@code DL_SERVER_SECRET}), which is not in the database. The value is bound to the ID of its delivery. Format: version
 * 1, 12-byte IV, ciphertext with the 16-byte tag.
 */
@Component
class PayloadCipher {

    private static final String LABEL = "dl/v1/outbox-payload";
    private static final byte VERSION = 1;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SecretKeySpec key;

    PayloadCipher(@Value("${dl.auth.server-secret}") String secret) {
        if (secret.length() < 32) {
            throw new IllegalStateException("Set DL_SERVER_SECRET in .env to at least 32 random characters");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            this.key = new SecretKeySpec(mac.doFinal(LABEL.getBytes(StandardCharsets.US_ASCII)), "AES");
        } catch (GeneralSecurityException missing) {
            throw new IllegalStateException("Every Java platform has HmacSHA256", missing);
        }
    }

    byte[] encrypt(UUID deliveryId, Content content) {
        return encrypt(deliveryId, JSON.writeValueAsBytes(content));
    }

    byte[] encrypt(UUID deliveryId, byte[] text) {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, deliveryId, iv).doFinal(text);
            return ByteBuffer.allocate(1 + IV_BYTES + encrypted.length).put(VERSION).put(iv).put(encrypted).array();
        } catch (GeneralSecurityException failed) {
            throw new IllegalStateException("A message could not be encrypted", failed);
        }
    }

    /**
     * Throws when the value was changed, belongs to another delivery, was written by another version of the server, or
     * the server secret is another one now. The exception never holds the text.
     */
    Content decrypt(UUID deliveryId, byte[] payload) throws GeneralSecurityException {
        if (payload.length <= 1 + IV_BYTES || payload[0] != VERSION) {
            throw new GeneralSecurityException("An unknown payload format");
        }
        ByteBuffer value = ByteBuffer.wrap(payload, 1, payload.length - 1);
        byte[] iv = new byte[IV_BYTES];
        value.get(iv);
        byte[] encrypted = new byte[value.remaining()];
        value.get(encrypted);
        byte[] text = cipher(Cipher.DECRYPT_MODE, deliveryId, iv).doFinal(encrypted);
        try {
            Content content = JSON.readValue(text, Content.class);
            if (content != null && content.channel() != null && content.text() != null) {
                return content;
            }
        } catch (JacksonException unreadable) {
            // Its message quotes the text, so it is not passed on.
        }
        throw new GeneralSecurityException("Not a stored message");
    }

    private Cipher cipher(int mode, UUID deliveryId, byte[] iv) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(ByteBuffer.allocate(17).put(VERSION).putLong(deliveryId.getMostSignificantBits())
                .putLong(deliveryId.getLeastSignificantBits()).array());
        return cipher;
    }
}
