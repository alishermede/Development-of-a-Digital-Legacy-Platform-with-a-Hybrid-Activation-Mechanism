package kz.dlp.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

class AuthKeyHasherTests {

    private final AuthKeyHasher hasher = new AuthKeyHasher();
    private final byte[] key = key(1);

    @Test
    void storesArgon2idWithItsParameters() {
        String hash = hasher.hash(key);

        assertThat(hash).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");
        assertThat(hash).doesNotContain(java.util.Base64.getEncoder().encodeToString(key));
        assertThat(hasher.hash(key)).as("a new salt every time").isNotEqualTo(hash);
        assertThat(hasher.needsRehash(hash)).isFalse();
    }

    @Test
    void matchesOnlyTheSameKey() {
        String hash = hasher.hash(key);

        assertThat(hasher.matches(key, hash)).isTrue();
        assertThat(hasher.matches(key(2), hash)).isFalse();
        byte[] oneBit = key.clone();
        oneBit[31] ^= 1;
        assertThat(hasher.matches(oneBit, hash)).isFalse();
    }

    @Test
    void anUnknownAccountNeverMatches() {
        assertThat(hasher.matches(key, null)).isFalse();
        assertThat(hasher.matches(new byte[32], null)).isFalse();
    }

    @Test
    void aHashWithWeakerParametersIsReplaced() {
        String old = new Argon2PasswordEncoder(16, 32, 1, 8 * 1024, 1)
                .encode(java.util.Base64.getEncoder().encodeToString(key));

        assertThat(hasher.matches(key, old)).isTrue();
        assertThat(hasher.needsRehash(old)).isTrue();
    }

    @Test
    void acceptsOnly32ByteKeys() {
        assertThatIllegalArgumentException().isThrownBy(() -> hasher.hash(new byte[31]));
        assertThatIllegalArgumentException().isThrownBy(() -> hasher.matches(new byte[33], null));
    }

    private static byte[] key(int start) {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (start + i);
        }
        return key;
    }
}
