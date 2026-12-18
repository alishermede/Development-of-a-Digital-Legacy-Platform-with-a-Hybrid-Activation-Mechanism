package kz.dlp.shared.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.crypto.params.HKDFParameters;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The same vectors as the crypto core (DIP-37): {@code test-vectors/crypto.json}, written by
 * {@code src/crypto-core/test/shared-vectors.test.ts}. Java computes every value with Bouncy Castle and the JDK
 * and must get the same bytes, so the server checks exactly what the browser and the Mini App produce.
 */
class CryptoVectorsTests {

    private static final HexFormat HEX = HexFormat.of();
    private static JsonNode vectors;
    private static byte[] publicKey;

    @BeforeAll
    static void readVectors() {
        // Maven runs tests in src/backend.
        vectors = JsonMapper.builder().build().readTree(Path.of("../../test-vectors/crypto.json").toFile());
        publicKey = hex(vectors.path("ed25519").path("publicKey"));
    }

    @Test
    void confirmationV2EncodingAndSignature() {
        JsonNode cases = cases("confirmationV2");
        assertThat(cases.size()).isGreaterThanOrEqualTo(2);
        for (JsonNode c : cases) {
            Confirmation confirmation = confirmation(c);
            byte[] signature = hex(c.path("signature"));

            assertThat(HEX.formatHex(confirmation.canonicalBytes())).as(c.path("name").asString())
                    .isEqualTo(c.path("encoded").asString());
            assertThat(Signatures.verifyConfirmation(publicKey, confirmation, signature)).isTrue();

            byte[] flipped = signature.clone();
            flipped[10] ^= 1;
            assertThat(Signatures.verifyConfirmation(publicKey, confirmation, flipped)).isFalse();
            var items = new ArrayList<>(confirmation.items());
            Confirmation.Item first = items.getFirst();
            items.set(0, new Confirmation.Item(first.capsuleId(), first.keyVersion() + 1, first.recipientId(),
                    first.sealedShare()));
            assertThat(Signatures.verifyConfirmation(publicKey, withItems(confirmation, items), signature)).isFalse();
            var reversed = new ArrayList<>(confirmation.items()).reversed();
            assertThat(Signatures.verifyConfirmation(publicKey, withItems(confirmation, reversed), signature)).isFalse();
        }
    }

    @Test
    void confirmationRefusesWhatTheCryptoCoreRefuses() {
        Confirmation valid = confirmation(cases("confirmationV2").get(0));
        Confirmation.Item item = valid.items().getFirst();

        assertThatIllegalArgumentException().isThrownBy(() -> withItems(valid, List.of()).canonicalBytes());
        assertThatIllegalArgumentException().isThrownBy(() -> withItems(valid, List.of(item, item)).canonicalBytes());
        assertThatIllegalArgumentException().isThrownBy(() -> withItems(valid, List.of(
                new Confirmation.Item(item.capsuleId(), 0, item.recipientId(), item.sealedShare()))).canonicalBytes());
        assertThatIllegalArgumentException().isThrownBy(() -> withItems(valid, List.of(
                new Confirmation.Item(item.capsuleId(), 1, item.recipientId(), new byte[0]))).canonicalBytes());
        assertThatIllegalArgumentException().isThrownBy(() -> new Confirmation("", valid.trustedPersonId(),
                valid.activationId(), valid.issuedAt(), valid.items()).canonicalBytes());
        assertThat(Signatures.verifyConfirmation(publicKey, withItems(valid, List.of()), new byte[64])).isFalse();
    }

    @Test
    void keyCheckSignature() {
        for (JsonNode c : cases("keyCheck")) {
            byte[] challenge = hex(c.path("challenge"));
            byte[] signature = hex(c.path("signature"));
            assertThat(Signatures.verifyKeyCheck(publicKey, challenge, signature)).isTrue();

            byte[] other = challenge.clone();
            other[0] ^= 1;
            assertThat(Signatures.verifyKeyCheck(publicKey, other, signature)).isFalse();
        }
        // A confirmation signature is never a valid key check, and short challenges are refused.
        JsonNode confirmation = cases("confirmationV2").get(0);
        assertThat(Signatures.verifyKeyCheck(publicKey, confirmation(confirmation).canonicalBytes(),
                hex(confirmation.path("signature")))).isFalse();
        assertThat(Signatures.verifyKeyCheck(publicKey, new byte[15], new byte[64])).isFalse();
        assertThat(Signatures.verifyKeyCheck(new byte[31], new byte[32], new byte[64])).isFalse();
    }

    @Test
    void safetyCodes() {
        for (JsonNode c : cases("safetyCode")) {
            String digits = SafetyCodes.of(hex(c.path("publicKey")));
            assertThat(digits).isEqualTo(c.path("digits").asString()).matches("[0-9]{12}");
            assertThat(digits.substring(0, 4) + " " + digits.substring(4, 8) + " " + digits.substring(8))
                    .isEqualTo(c.path("display").asString());
        }
    }

    @Test
    void argon2idMatchesLibsodium() {
        for (JsonNode c : cases("argon2id")) {
            byte[] output = argon2id(c.path("password").asString().getBytes(StandardCharsets.UTF_8),
                    hex(c.path("salt")), c.path("opsLimit").asInt(), c.path("memLimitBytes").asInt());
            assertThat(HEX.formatHex(output)).isEqualTo(c.path("output").asString());
        }
    }

    @Test
    void ownerAuthenticationKey() {
        JsonNode c = cases("ownerAuthenticationKey").get(0);
        String password = Normalizer.normalize(c.path("password").asString(), Normalizer.Form.NFKC);
        byte[] master = argon2id(password.getBytes(StandardCharsets.UTF_8), hex(c.path("salt")),
                c.path("opsLimit").asInt(), c.path("memLimitBytes").asInt());
        byte[] authKey = hkdf(master, "dl/v1/owner-authentication-key");
        assertThat(HEX.formatHex(authKey)).isEqualTo(c.path("authenticationKey").asString());
    }

    @Test
    void recoveryAuthenticationKey() {
        for (JsonNode c : cases("recoveryAuthenticationKey")) {
            byte[] key = hkdf(hex(c.path("recoveryKey")), "dl/v1/recovery-authentication-key");
            assertThat(HEX.formatHex(key)).isEqualTo(c.path("recoveryAuthKey").asString());
        }
    }

    @Test
    void tokenHashes() {
        for (JsonNode c : cases("tokenHash")) {
            byte[] token = Base64.getUrlDecoder().decode(c.path("base64url").asString());
            assertThat(HEX.formatHex(token)).isEqualTo(c.path("token").asString());
            assertThat(HEX.formatHex(TokenHashes.of(token))).isEqualTo(c.path("sha256").asString());
        }
        assertThatIllegalArgumentException().isThrownBy(() -> TokenHashes.of(new byte[31]));
    }

    // Every section must have cases: a renamed section would otherwise pass without checking anything.
    private static JsonNode cases(String section) {
        JsonNode cases = vectors.path(section).path("cases");
        assertThat(cases.isEmpty()).as(section).isFalse();
        return cases;
    }

    private static Confirmation confirmation(JsonNode c) {
        List<Confirmation.Item> items = new ArrayList<>();
        for (JsonNode i : c.path("items")) {
            items.add(new Confirmation.Item(i.path("capsuleId").asString(), i.path("keyVersion").asLong(),
                    i.path("recipientId").asString(), hex(i.path("sealedShare"))));
        }
        return new Confirmation(c.path("ownerId").asString(), c.path("trustedPersonId").asString(),
                c.path("activationId").asString(), c.path("issuedAt").asString(), items);
    }

    private static Confirmation withItems(Confirmation c, List<Confirmation.Item> items) {
        return new Confirmation(c.ownerId(), c.trustedPersonId(), c.activationId(), c.issuedAt(), items);
    }

    // libsodium's crypto_pwhash: Argon2id v1.3, parallelism 1, memory in bytes.
    private static byte[] argon2id(byte[] password, byte[] salt, int iterations, int memoryBytes) {
        var generator = new Argon2BytesGenerator();
        generator.init(new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(iterations)
                .withMemoryAsKB(memoryBytes / 1024)
                .withParallelism(1)
                .withSalt(salt)
                .build());
        byte[] out = new byte[32];
        generator.generateBytes(password, out);
        return out;
    }

    // HKDF-SHA-256 with an empty salt (RFC 5869: a salt of zeros), 32 bytes.
    private static byte[] hkdf(byte[] key, String info) {
        var generator = new HKDFBytesGenerator(new SHA256Digest());
        generator.init(new HKDFParameters(key, null, info.getBytes(StandardCharsets.UTF_8)));
        byte[] out = new byte[32];
        generator.generateBytes(out, 0, out.length);
        return out;
    }

    private static byte[] hex(JsonNode value) {
        return HEX.parseHex(value.asString());
    }
}
