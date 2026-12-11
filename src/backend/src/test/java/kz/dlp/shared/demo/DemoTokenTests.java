package kz.dlp.shared.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;

class DemoTokenTests {

    static final String TOKEN = "0123456789abcdef0123456789abcdef";

    @Test
    void refusesMissingOrShortTokens() {
        assertThatIllegalStateException().isThrownBy(() -> new DemoToken(null));
        assertThatIllegalStateException().isThrownBy(() -> new DemoToken(""));
        assertThatIllegalStateException().isThrownBy(() -> new DemoToken(" ".repeat(40)));
        assertThatIllegalStateException().isThrownBy(() -> new DemoToken(TOKEN.substring(1)))
                .withMessageContaining("DL_DEMO_TOKEN");
    }

    @Test
    void matchesOnlyTheSameToken() {
        DemoToken token = new DemoToken(TOKEN);

        assertThat(token.matches(TOKEN)).isTrue();
        assertThat(token.matches(null)).isFalse();
        assertThat(token.matches("")).isFalse();
        assertThat(token.matches(TOKEN.substring(1))).isFalse();
        assertThat(token.matches(TOKEN + "0")).isFalse();
        assertThat(token.matches(TOKEN.toUpperCase())).isFalse();
    }
}
