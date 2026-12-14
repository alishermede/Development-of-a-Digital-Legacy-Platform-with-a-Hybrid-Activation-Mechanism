package kz.dlp.auth;

import java.util.Base64;
import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Slow hash of the keys that prove an owner's identity: {@code authKey} at login and {@code recoveryAuthKey} at
 * recovery (FR-CRY-12). Both are 32 bytes from HKDF in the browser; the server never stores them, only an Argon2id
 * hash, so a leaked database gives a password guesser one more Argon2id per guess.
 *
 * <p>Parameters: Argon2id, 19 MiB, 2 iterations, parallelism 1, 16-byte salt, 32-byte hash, the minimum of the
 * OWASP Password Storage Cheat Sheet, the same as the client minimum (FR-CRY-14). The stored string is the PHC
 * format, {@code $argon2id$v=19$m=19456,t=2,p=1$salt$hash}, so it carries its parameters and an old hash can be
 * replaced after a successful login when the parameters change ({@link #needsRehash}).
 */
@Component
public class AuthKeyHasher {

    static final int KEY_BYTES = 32;

    private final Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    // Checked instead when there is no account, so that an unknown address takes as long as a wrong key.
    private final String unknownAccountHash = argon2.encode(input(new byte[KEY_BYTES]));

    /** The PHC string to store for a key. */
    public String hash(byte[] key) {
        return argon2.encode(input(key));
    }

    /**
     * Whether the key matches the stored hash, in constant time. With no stored hash (no account) the check runs
     * against a fixed hash and the answer is {@code false}, so the response time does not show that the account is
     * missing.
     */
    public boolean matches(byte[] key, @Nullable String storedHash) {
        if (storedHash == null) {
            argon2.matches(input(key), unknownAccountHash);
            return false;
        }
        return argon2.matches(input(key), storedHash);
    }

    /** Whether the hash was made with weaker parameters than the current ones. */
    public boolean needsRehash(String storedHash) {
        return argon2.upgradeEncoding(storedHash);
    }

    // The encoder hashes text; standard Base64 of the 32 bytes has one form per key.
    private static String input(byte[] key) {
        if (key.length != KEY_BYTES) {
            throw new IllegalArgumentException("Authentication keys have 32 bytes");
        }
        return Base64.getEncoder().encodeToString(key);
    }
}
