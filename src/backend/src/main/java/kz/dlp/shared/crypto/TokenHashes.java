package kz.dlp.shared.crypto;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Tokens the server issues (sessions, CSRF, invitations, check-in links, email confirmation) are 32 random bytes;
 * the database keeps only their SHA-256, so a dump gives no usable token (contract, "Authentication").
 */
public final class TokenHashes {

    public static final int TOKEN_BYTES = 32;

    private TokenHashes() {
    }

    /** SHA-256 of the 32 bytes of a token, not of its Base64url text. */
    public static byte[] of(byte[] token) {
        if (token.length != TOKEN_BYTES) {
            throw new IllegalArgumentException("A token has 32 bytes");
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(token);
        }
        catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("Every Java platform has SHA-256", missing);
        }
    }
}
