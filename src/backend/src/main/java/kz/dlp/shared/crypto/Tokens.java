package kz.dlp.shared.crypto;

import java.security.SecureRandom;
import java.util.Base64;
import org.jspecify.annotations.Nullable;

/**
 * Tokens the server issues (sessions, CSRF, email confirmation, invitations): 32 random bytes, sent as Base64url without padding (43 characters) and stored only as
 * their SHA-256 ({@link TokenHashes}).
 */
public final class Tokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Tokens() {
    }

    /** A token as the client gets it, and the SHA-256 the server stores. */
    public record Issued(String value, byte[] hash) {
    }

    /** A new token. */
    public static Issued issue() {
        byte[] token = new byte[TokenHashes.TOKEN_BYTES];
        RANDOM.nextBytes(token);
        return new Issued(Base64.getUrlEncoder().withoutPadding().encodeToString(token), TokenHashes.of(token));
    }

    /** SHA-256 of a token sent by a client, or {@code null} if the text cannot be a token of this server. */
    public static byte @Nullable [] hash(@Nullable String token) {
        if (token == null || token.length() != 43) {
            return null;
        }
        try {
            return TokenHashes.of(Base64.getUrlDecoder().decode(token));
        } catch (IllegalArgumentException notBase64Url) {
            return null;
        }
    }
}
