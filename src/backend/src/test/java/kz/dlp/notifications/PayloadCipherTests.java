package kz.dlp.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The text of a message that waits for its next attempt. */
class PayloadCipherTests {

    private static final String SECRET = "a-server-secret-of-a-test-0123456789";

    private final PayloadCipher cipher = new PayloadCipher(SECRET);
    private final UUID id = UUID.randomUUID();
    private final Content content = Content.telegramButton("Вы на связи?", "Со мной всё хорошо", "ci:token");

    @Test
    void aStoredTextIsReadOnlyWithTheSameSecretAndForItsOwnDelivery() throws Exception {
        byte[] stored = cipher.encrypt(id, content);

        assertThat(cipher.decrypt(id, stored)).isEqualTo(content);
        assertThat(new PayloadCipher(SECRET).decrypt(id, stored)).as("after a restart").isEqualTo(content);
        assertThatThrownBy(() -> cipher.decrypt(UUID.randomUUID(), stored)).as("moved to another row")
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> new PayloadCipher(SECRET + "x").decrypt(id, stored)).as("another server secret")
                .isInstanceOf(GeneralSecurityException.class);
        stored[stored.length - 1] ^= 1;
        assertThatThrownBy(() -> cipher.decrypt(id, stored)).as("a changed value")
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> cipher.decrypt(id, new byte[] {1, 2})).isInstanceOf(GeneralSecurityException.class);
    }

    @Test
    void theStoredValueShowsNothingAndDiffersEveryTime() {
        byte[] stored = cipher.encrypt(id, content);

        assertThat(new String(stored, StandardCharsets.UTF_8)).doesNotContain("связи", "ci:token");
        assertThat(cipher.encrypt(id, content)).isNotEqualTo(stored);
    }

    @Test
    void aShortSecretIsRefused() {
        assertThatThrownBy(() -> new PayloadCipher("short")).isInstanceOf(IllegalStateException.class);
    }
}
