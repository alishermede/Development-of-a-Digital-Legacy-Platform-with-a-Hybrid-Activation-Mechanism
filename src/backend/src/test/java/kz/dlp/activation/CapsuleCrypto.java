package kz.dlp.activation;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.bouncycastle.crypto.digests.Blake2bDigest;
import org.bouncycastle.crypto.digests.SHA512Digest;
import org.bouncycastle.crypto.engines.Salsa20Engine;
import org.bouncycastle.crypto.engines.XSalsa20Engine;
import org.bouncycastle.crypto.macs.Poly1305;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithIV;
import org.bouncycastle.math.ec.rfc7748.X25519;
import org.bouncycastle.util.Pack;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the browser and the Mini App do with a capsule ({@code src/crypto-core}: capsule.ts, aead.ts, sharing.ts,
 * identity.ts), for tests only: the server never encrypts, splits or opens anything. {@link CapsuleCryptoTests}
 * opens a capsule written by the crypto core with it.
 */
final class CapsuleCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final BigInteger P = BigInteger.TWO.pow(255).subtract(BigInteger.valueOf(19));
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int MAC_BYTES = 16;

    private CapsuleCrypto() {
    }

    static byte[] newKey() {
        return random(KEY_BYTES);
    }

    // AES-256-GCM: version | IV | ciphertext and tag, bound to the capsule and the field

    static byte[] encryptTitle(byte[] key, String capsuleId, String title) {
        return encrypt(key, capsuleId, "title", utf8(title));
    }

    static String decryptTitle(byte[] key, String capsuleId, byte[] ciphertext) {
        return new String(decrypt(key, capsuleId, "title", ciphertext), StandardCharsets.UTF_8);
    }

    /** The content container with a text and no files: version | manifest length | manifest. */
    static byte[] encryptText(byte[] key, String capsuleId, String text) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("text", text);
        manifest.put("files", List.of());
        byte[] json = JSON.writeValueAsBytes(manifest);
        byte[] container = ByteBuffer.allocate(5 + json.length).put((byte) 1).putInt(json.length).put(json).array();
        return encrypt(key, capsuleId, "content", container);
    }

    static String decryptText(byte[] key, String capsuleId, byte[] ciphertext) {
        ByteBuffer container = ByteBuffer.wrap(decrypt(key, capsuleId, "content", ciphertext));
        require(container.get() == 1, "container version");
        byte[] manifest = new byte[container.getInt()];
        container.get(manifest);
        return JSON.readTree(manifest).path("text").asString();
    }

    private static byte[] encrypt(byte[] key, String capsuleId, String field, byte[] plaintext) {
        byte[] iv = random(IV_BYTES);
        return concat(new byte[] {1}, iv, aes(Cipher.ENCRYPT_MODE, key, iv, capsuleId, field, plaintext));
    }

    private static byte[] decrypt(byte[] key, String capsuleId, String field, byte[] ciphertext) {
        require(ciphertext[0] == 1, "ciphertext version");
        return aes(Cipher.DECRYPT_MODE, key, Arrays.copyOfRange(ciphertext, 1, 1 + IV_BYTES), capsuleId, field,
                Arrays.copyOfRange(ciphertext, 1 + IV_BYTES, ciphertext.length));
    }

    private static byte[] aes(int mode, byte[] key, byte[] iv, String capsuleId, String field, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            cipher.updateAAD(concat(new byte[] {1}, utf8("dl/aead/capsule\0" + capsuleId + "\0" + field)));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Not a ciphertext of this key, capsule and field", e);
        }
    }

    // Shamir over GF(2^8); a share package is version | scheme | k | n | one byte per key byte | x

    static List<byte[]> split(byte[] key, int k, int n) {
        byte[][] shares = new byte[n][KEY_BYTES + 1];
        for (int share = 0; share < n; share++) {
            shares[share][KEY_BYTES] = (byte) (share + 1);
        }
        for (int i = 0; i < KEY_BYTES; i++) {
            byte[] coefficients = random(k);
            coefficients[0] = key[i];
            for (int share = 0; share < n; share++) {
                int value = 0;
                for (int degree = k - 1; degree >= 0; degree--) {
                    value = multiply(value, share + 1) ^ (coefficients[degree] & 0xff);
                }
                shares[share][i] = (byte) value;
            }
        }
        return Arrays.stream(shares).map(share -> concat(new byte[] {1, 1, (byte) k, (byte) n}, share)).toList();
    }

    /** The key from exactly these share packages. With fewer than k, or with wrong ones, the result is a wrong key. */
    static byte[] combine(List<byte[]> packages) {
        byte[] key = new byte[KEY_BYTES];
        for (byte[] share : packages) {
            require(share.length == 4 + KEY_BYTES + 1 && share[0] == 1 && share[1] == 1, "share package");
            int x = share[4 + KEY_BYTES] & 0xff;
            int basis = 1;
            for (byte[] other : packages) {
                int otherX = other[4 + KEY_BYTES] & 0xff;
                if (other != share) {
                    basis = multiply(basis, multiply(otherX, inverse(x ^ otherX)));
                }
            }
            for (int i = 0; i < KEY_BYTES; i++) {
                key[i] ^= (byte) multiply(share[4 + i] & 0xff, basis);
            }
        }
        return key;
    }

    private static int multiply(int a, int b) {
        int product = 0;
        for (int x = a, y = b; y != 0; y >>= 1, x = (x << 1) ^ ((x & 0x80) != 0 ? 0x11b : 0)) {
            product ^= (y & 1) != 0 ? x : 0;
        }
        return product;
    }

    // a^254 is the inverse of a in GF(2^8).
    private static int inverse(int a) {
        require(a != 0, "two shares with the same x");
        int result = 1;
        for (int i = 0; i < 254; i++) {
            result = multiply(result, a);
        }
        return result;
    }

    // libsodium's sealed box to the X25519 key derived from an Ed25519 key: ephemeral key | tag | ciphertext

    static byte[] seal(byte[] ed25519PublicKey, byte[] data) {
        byte[] recipient = montgomery(ed25519PublicKey);
        byte[] ephemeral = random(KEY_BYTES);
        byte[] ephemeralPublic = new byte[KEY_BYTES];
        X25519.scalarMultBase(ephemeral, 0, ephemeralPublic, 0);
        XSalsa20Engine cipher = boxCipher(ephemeral, recipient, ephemeralPublic, recipient);
        byte[] macKey = keystream(cipher);
        byte[] ciphertext = new byte[data.length];
        cipher.processBytes(data, 0, data.length, ciphertext, 0);
        return concat(ephemeralPublic, mac(macKey, ciphertext), ciphertext);
    }

    static byte[] open(Ed25519PrivateKeyParameters identity, byte[] sealed) {
        byte[] ephemeralPublic = Arrays.copyOf(sealed, KEY_BYTES);
        byte[] mac = Arrays.copyOfRange(sealed, KEY_BYTES, KEY_BYTES + MAC_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(sealed, KEY_BYTES + MAC_BYTES, sealed.length);
        var sha512 = new SHA512Digest();
        sha512.update(identity.getEncoded(), 0, KEY_BYTES);
        byte[] secret = new byte[64];
        sha512.doFinal(secret, 0);
        XSalsa20Engine cipher = boxCipher(Arrays.copyOf(secret, KEY_BYTES), ephemeralPublic, ephemeralPublic,
                montgomery(identity.generatePublicKey().getEncoded()));
        require(Arrays.equals(mac, mac(keystream(cipher), ciphertext)), "sealed box of this key");
        byte[] data = new byte[ciphertext.length];
        cipher.processBytes(ciphertext, 0, ciphertext.length, data, 0);
        return data;
    }

    // crypto_box: XSalsa20 with HSalsa20(X25519 result) and the nonce BLAKE2b-192(ephemeral key | recipient key).
    private static XSalsa20Engine boxCipher(byte[] secret, byte[] peer, byte[] ephemeralPublic, byte[] recipient) {
        byte[] shared = new byte[KEY_BYTES];
        X25519.scalarMult(secret, 0, peer, 0, shared, 0);
        var blake = new Blake2bDigest(192);
        blake.update(ephemeralPublic, 0, KEY_BYTES);
        blake.update(recipient, 0, KEY_BYTES);
        byte[] nonce = new byte[24];
        blake.doFinal(nonce, 0);
        var cipher = new XSalsa20Engine();
        cipher.init(true, new ParametersWithIV(new KeyParameter(hsalsa20(shared)), nonce));
        return cipher;
    }

    // HSalsa20 with a zero input: the Salsa20 core without its final addition, words 0, 5, 10, 15, 6, 7, 8, 9.
    private static byte[] hsalsa20(byte[] key) {
        int[] sigma = Pack.littleEndianToInt(utf8("expand 32-byte k"), 0, 4);
        int[] k = Pack.littleEndianToInt(key, 0, 8);
        int[] in = {sigma[0], k[0], k[1], k[2], k[3], sigma[1], 0, 0, 0, 0, sigma[2], k[4], k[5], k[6], k[7], sigma[3]};
        int[] out = new int[16];
        Salsa20Engine.salsaCore(20, in, out);
        int[] words = Arrays.stream(new int[] {0, 5, 10, 15, 6, 7, 8, 9}).map(i -> out[i] - in[i]).toArray();
        return Pack.intToLittleEndian(words);
    }

    // The first 32 bytes of the key stream are the key of Poly1305; the message starts after them.
    private static byte[] keystream(XSalsa20Engine cipher) {
        byte[] first = new byte[KEY_BYTES];
        cipher.processBytes(new byte[KEY_BYTES], 0, KEY_BYTES, first, 0);
        return first;
    }

    private static byte[] mac(byte[] key, byte[] ciphertext) {
        var poly = new Poly1305();
        poly.init(new KeyParameter(key));
        poly.update(ciphertext, 0, ciphertext.length);
        byte[] mac = new byte[MAC_BYTES];
        poly.doFinal(mac, 0);
        return mac;
    }

    // The X25519 public key of an Ed25519 public key: u = (1 + y) / (1 - y) mod 2^255 - 19, little-endian.
    private static byte[] montgomery(byte[] ed25519PublicKey) {
        byte[] y = reversed(ed25519PublicKey);
        y[0] &= 0x7f;
        BigInteger value = new BigInteger(1, y);
        BigInteger u = BigInteger.ONE.add(value).multiply(BigInteger.ONE.subtract(value).modInverse(P)).mod(P);
        byte[] big = u.toByteArray();
        byte[] fixed = new byte[KEY_BYTES];
        int length = Math.min(big.length, KEY_BYTES);
        System.arraycopy(big, big.length - length, fixed, KEY_BYTES - length, length);
        return reversed(fixed);
    }

    private static byte[] reversed(byte[] bytes) {
        byte[] reversed = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            reversed[i] = bytes[bytes.length - 1 - i];
        }
        return reversed;
    }

    private static byte[] concat(byte[]... parts) {
        ByteBuffer all = ByteBuffer.allocate(Arrays.stream(parts).mapToInt(part -> part.length).sum());
        for (byte[] part : parts) {
            all.put(part);
        }
        return all.array();
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String what) {
        if (!condition) {
            throw new IllegalArgumentException("Not a valid " + what);
        }
    }
}
