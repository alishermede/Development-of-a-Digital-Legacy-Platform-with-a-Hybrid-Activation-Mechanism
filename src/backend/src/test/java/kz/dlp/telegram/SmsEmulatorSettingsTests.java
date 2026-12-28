package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

/** The settings of the SMS emulator, without Spring: the drop rate and the token of the second bot. */
class SmsEmulatorSettingsTests {

    private static final String TOKEN = "123456:test-only-bot-token";

    private final List<SendMessage> sent = new CopyOnWriteArrayList<>();
    private final SmsEmulatorTransport transport = message -> {
        sent.add(message);
        return DeliveryResult.accepted(null);
    };
    private final SmsEmulatorNumbers numbers = new SmsEmulatorNumbers(null) {
        @Override
        Optional<Long> userOf(String phone) {
            return Optional.of(42L);
        }
    };
    private final MutableSecurityClock clock = new MutableSecurityClock(Instant.parse("2026-12-24T09:00:00Z"));

    @Test
    void aDropRateOfOneDropsEveryMessageAndZeroNone() {
        SmsEmulator dropping = new SmsEmulator(transport, numbers, clock, 1, "", TOKEN);
        for (int i = 0; i < 20; i++) {
            assertThat(dropping.send("+77051234567", "text").accepted()).isFalse();
        }
        assertThat(sent).as("a dropped message is never sent").isEmpty();

        SmsEmulator delivering = new SmsEmulator(transport, numbers, clock, 0, "", TOKEN);
        assertThat(delivering.send("+77051234567", "text").accepted()).isTrue();
        assertThat(sent).hasSize(1);
    }

    @Test
    void theDropRateIsAShareFromZeroToOne() {
        for (double rate : new double[] {-0.1, 1.1, Double.NaN}) {
            assertThatThrownBy(() -> new SmsEmulator(transport, numbers, clock, rate, "", TOKEN))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("drop-rate");
        }
    }

    @Test
    void theEmulatorNeverPollsTheMainBot() {
        assertThatThrownBy(() -> new SmsEmulator(transport, numbers, clock, 0, TOKEN, TOKEN))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("second bot");
    }
}
