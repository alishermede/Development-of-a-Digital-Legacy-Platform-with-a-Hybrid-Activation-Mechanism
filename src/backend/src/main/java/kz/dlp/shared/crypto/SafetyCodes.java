package kz.dlp.shared.crypto;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.bouncycastle.crypto.digests.Blake2bDigest;

/**
 * The safety code of a public key (FR-CRY-11), as the crypto core computes it: BLAKE2b-256 of
 * {@code "dl/v1/safety-code" | public key}, the first 8 bytes as an unsigned big-endian number modulo 10^12.
 * The server sends it as 12 digits ({@code Person.safetyCode}); the browser recomputes it before verify-key.
 */
public final class SafetyCodes {

    private static final byte[] DOMAIN = "dl/v1/safety-code".getBytes(StandardCharsets.UTF_8);
    private static final BigInteger MODULUS = BigInteger.TEN.pow(12);

    private SafetyCodes() {
    }

    /** 12 decimal digits with leading zeros. */
    public static String of(byte[] publicKey) {
        if (publicKey.length != Signatures.PUBLIC_KEY_BYTES) {
            throw new IllegalArgumentException("An Ed25519 public key has 32 bytes");
        }
        var blake = new Blake2bDigest(256);
        blake.update(DOMAIN, 0, DOMAIN.length);
        blake.update(publicKey, 0, publicKey.length);
        byte[] digest = new byte[32];
        blake.doFinal(digest, 0);
        BigInteger value = new BigInteger(1, Arrays.copyOf(digest, 8));
        return String.format("%012d", value.mod(MODULUS));
    }
}
