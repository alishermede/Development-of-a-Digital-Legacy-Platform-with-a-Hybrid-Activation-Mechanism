package kz.dlp.auth;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Answers for an address without an account, so that prelogin and recovery look the same whether or not the account
 * exists (NFR-SEC-13). Each value is HMAC-SHA-256 under the server secret ({@code DL_SERVER_SECRET}) of a label and
 * the address: the same address always gets the same answer, and without the secret nobody can tell it from a real
 * one.
 */
@Component
class FakeAnswers {

    /** Length of a wrapped account key in format version 1: version, IV, 32-byte key, tag. */
    static final int WRAPPED_KEY_BYTES = 1 + 12 + 32 + 16;
    static final int SALT_BYTES = 16;

    private final SecretKeySpec key;

    FakeAnswers(@Value("${dl.auth.server-secret}") String secret) {
        if (secret.length() < 32) {
            throw new IllegalStateException("Set DL_SERVER_SECRET in .env to at least 32 random characters");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** A salt in place of the stored one ({@code POST /auth/prelogin}). */
    byte[] salt(String email) {
        return Arrays.copyOf(hmac("dl/v1/fake-salt", email, 0), SALT_BYTES);
    }

    /** An owner ID in place of the real one ({@code POST /auth/recovery/start}): a version 4 UUID like the browser's. */
    UUID ownerId(String email) {
        ByteBuffer bytes = ByteBuffer.wrap(hmac("dl/v1/fake-owner-id", email, 0));
        long high = (bytes.getLong() & ~0xF000L) | 0x4000L;
        long low = (bytes.getLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(high, low);
    }

    /** An account key wrapped with the recovery key, in place of the real one: the same version byte and length. */
    byte[] wrappedAccountKey(String email) {
        byte[] first = hmac("dl/v1/fake-wrapped-key", email, 1);
        byte[] second = hmac("dl/v1/fake-wrapped-key", email, 2);
        byte[] value = new byte[WRAPPED_KEY_BYTES];
        value[0] = 1;
        System.arraycopy(first, 0, value, 1, first.length);
        System.arraycopy(second, 0, value, 1 + first.length, WRAPPED_KEY_BYTES - 1 - first.length);
        return value;
    }

    // Label, a zero byte, the address and a block number: no two inputs share an encoding.
    private byte[] hmac(String label, String email, int block) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(label.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) 0);
            mac.update(email.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) 0);
            mac.update((byte) block);
            return mac.doFinal();
        } catch (NoSuchAlgorithmException | InvalidKeyException missing) {
            throw new IllegalStateException("Every Java platform has HmacSHA256", missing);
        }
    }
}
