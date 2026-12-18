package kz.dlp.shared.system;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.Test;

class SystemControllerTests {

    @Test
    void healthReportsTheDemoClock() {
        var demo = new DemoBusinessClock(new MutableSecurityClock(Instant.EPOCH), BigDecimal.valueOf(8640));

        var health = new SystemController("test", demo).getHealth().getBody();

        assertThat(health.getClock().getDemo()).isTrue();
    }
}
