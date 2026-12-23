package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link CapsuleCrypto}, the test helper of the evaluation scenarios, opens the capsule that the crypto core wrote
 * ({@code test-vectors/capsule.json}, from {@code src/crypto-core/test/capsule-vectors.test.ts}). What Java writes is
 * checked with the same Java functions that open the crypto core's bytes, so both sides use one format.
 */
class CapsuleCryptoTests {

    private static JsonNode vector;
    private static String capsuleId;
    private static byte[] key;
    private static Ed25519PrivateKeyParameters recipient;

    @BeforeAll
    static void readVector() {
        vector = JsonMapper.builder().build().readTree(Path.of("../../test-vectors/capsule.json").toFile());
        capsuleId = vector.path("capsuleId").asString();
        key = hex(vector.path("capsuleKey"));
        recipient = identity(vector.path("recipientSeed"));
    }

    @Test
    void opensTheCapsuleOfTheCryptoCore() {
        assertThat(recipient.generatePublicKey().getEncoded()).isEqualTo(hex(vector.path("recipientPublicKey")));
        assertThat(CapsuleCrypto.decryptTitle(key, capsuleId, hex(vector.path("encryptedTitle"))))
                .isEqualTo(vector.path("title").asString());
        assertThat(CapsuleCrypto.decryptText(key, capsuleId, hex(vector.path("encryptedContent"))))
                .isEqualTo(vector.path("text").asString());
        assertThat(CapsuleCrypto.open(recipient, hex(vector.path("keySealedToRecipient")))).isEqualTo(key);

        List<byte[]> own = new ArrayList<>();
        List<byte[]> resealed = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            own.add(CapsuleCrypto.open(identity(vector.path("trustedSeeds").get(i)),
                    hex(vector.path("sealedShares").get(i))));
            resealed.add(CapsuleCrypto.open(recipient, hex(vector.path("resealedShares").get(i))));
            assertThat(resealed.get(i)).isEqualTo(own.get(i));
        }
        assertEveryPairButNoSingleShareGives(resealed, key);
    }

    @Test
    void whatJavaWritesOpensWithTheSameFunctions() {
        byte[] fresh = CapsuleCrypto.newKey();
        List<byte[]> shares = CapsuleCrypto.split(fresh, 2, 3);
        assertThat(shares.getFirst()).hasSameSizeAs(CapsuleCrypto.open(recipient,
                hex(vector.path("resealedShares").get(0))));
        assertEveryPairButNoSingleShareGives(shares, fresh);
        byte[] sealed = CapsuleCrypto.seal(recipient.generatePublicKey().getEncoded(), shares.getFirst());
        assertThat(sealed).hasSameSizeAs(hex(vector.path("resealedShares").get(0)));
        assertThat(CapsuleCrypto.open(recipient, sealed)).isEqualTo(shares.getFirst());
        byte[] content = CapsuleCrypto.encryptText(fresh, capsuleId, "текст");
        assertThat(CapsuleCrypto.decryptText(fresh, capsuleId, content)).isEqualTo("текст");
    }

    @Test
    void aWrongKeyCapsuleOrBoxIsRefused() {
        byte[] content = hex(vector.path("encryptedContent"));
        assertThatIllegalArgumentException().isThrownBy(
                () -> CapsuleCrypto.decryptText(CapsuleCrypto.newKey(), capsuleId, content));
        assertThatIllegalArgumentException().isThrownBy(
                () -> CapsuleCrypto.decryptText(key, "another-capsule", content));
        assertThatIllegalArgumentException().isThrownBy(() -> CapsuleCrypto.open(
                identity(vector.path("trustedSeeds").get(0)), hex(vector.path("resealedShares").get(0))));
    }

    private static void assertEveryPairButNoSingleShareGives(List<byte[]> shares, byte[] expected) {
        for (int i = 0; i < shares.size(); i++) {
            assertThat(CapsuleCrypto.combine(List.of(shares.get(i)))).as("one share").isNotEqualTo(expected);
            for (int j = i + 1; j < shares.size(); j++) {
                assertThat(CapsuleCrypto.combine(List.of(shares.get(i), shares.get(j)))).isEqualTo(expected);
            }
        }
    }

    private static Ed25519PrivateKeyParameters identity(JsonNode seed) {
        return new Ed25519PrivateKeyParameters(hex(seed));
    }

    private static byte[] hex(JsonNode value) {
        return HexFormat.of().parseHex(value.asString());
    }
}
