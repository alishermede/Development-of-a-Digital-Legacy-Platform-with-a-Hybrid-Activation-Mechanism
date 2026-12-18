package kz.dlp.shared.crypto;

import java.nio.charset.StandardCharsets;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;

/**
 * Checks of the Ed25519 signatures made in the Mini App (FR-CRY-10, FR-CRY-16). Each message starts with its own
 * domain label and a zero byte, so a signature of one kind is never valid as another.
 */
public final class Signatures {

    public static final int PUBLIC_KEY_BYTES = 32;
    public static final int SIGNATURE_BYTES = 64;
    public static final int MIN_CHALLENGE_BYTES = 16;

    private static final byte[] KEY_CHECK_DOMAIN = "dl/v1/key-check".getBytes(StandardCharsets.UTF_8);

    private Signatures() {
    }

    /**
     * Whether {@code signature} is the signature of the confirmation by the key. A confirmation the crypto core
     * would refuse to encode is not valid either.
     */
    public static boolean verifyConfirmation(byte[] publicKey, Confirmation confirmation, byte[] signature) {
        byte[] message;
        try {
            message = confirmation.canonicalBytes();
        }
        catch (IllegalArgumentException invalid) {
            return false;
        }
        return verify(publicKey, message, signature);
    }

    /** Whether {@code signature} signs {@code "dl/v1/key-check" 0x00 | challenge}; challenges are at least 16 bytes. */
    public static boolean verifyKeyCheck(byte[] publicKey, byte[] challenge, byte[] signature) {
        if (challenge.length < MIN_CHALLENGE_BYTES) {
            return false;
        }
        byte[] message = new byte[KEY_CHECK_DOMAIN.length + 1 + challenge.length];
        System.arraycopy(KEY_CHECK_DOMAIN, 0, message, 0, KEY_CHECK_DOMAIN.length);
        System.arraycopy(challenge, 0, message, KEY_CHECK_DOMAIN.length + 1, challenge.length);
        return verify(publicKey, message, signature);
    }

    static boolean verify(byte[] publicKey, byte[] message, byte[] signature) {
        if (publicKey.length != PUBLIC_KEY_BYTES || signature.length != SIGNATURE_BYTES) {
            return false;
        }
        try {
            var signer = new Ed25519Signer();
            signer.init(false, new Ed25519PublicKeyParameters(publicKey, 0));
            signer.update(message, 0, message.length);
            return signer.verifySignature(signature);
        }
        catch (IllegalArgumentException invalidKey) {
            return false;
        }
    }
}
