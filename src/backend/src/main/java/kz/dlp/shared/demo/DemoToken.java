package kz.dlp.shared.demo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.jspecify.annotations.Nullable;

/**
 * The demo token from {@code DL_DEMO_TOKEN}. Only its SHA-256 is kept, and digests are compared in constant time,
 * so the comparison does not reveal how much of a guess was right.
 *
 * <p>Binding to 127.0.0.1 is not enough on its own: a web page open in the presenter's browser can send requests to
 * localhost. It cannot add the {@code X-DL-Demo-Token} header to a cross-origin request without a CORS preflight,
 * which the server never allows, and it does not know the token.
 */
final class DemoToken {

    static final int MIN_LENGTH = 32;

    private final byte[] hash;

    DemoToken(@Nullable String token) {
        if (token == null || token.isBlank() || token.length() < MIN_LENGTH) {
            throw new IllegalStateException(
                    "The demo profile needs DL_DEMO_TOKEN with at least " + MIN_LENGTH + " characters");
        }
        this.hash = sha256(token);
    }

    boolean matches(@Nullable String candidate) {
        return candidate != null && MessageDigest.isEqual(hash, sha256(candidate));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
