package kz.dlp.shared.system;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Properties;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.GitProperties;

class SystemControllerTests {

    @Test
    void healthReportsTheDemoClock() {
        var demo = new DemoBusinessClock(new MutableSecurityClock(Instant.EPOCH), BigDecimal.valueOf(8640));

        var health = new SystemController("test", demo).getHealth().getBody();

        assertThat(health.getClock().getDemo()).isTrue();
    }

    @Test
    void versionIsTheCommitOrTheProjectVersion() {
        Properties git = new Properties();
        git.setProperty("commit.id", "0beb36d2a1c4e5f60718293a4b5c6d7e8f901234");
        git.setProperty("commit.id.abbrev", "0beb36d");

        assertThat(SystemController.version("0.1.0-SNAPSHOT", new GitProperties(git))).isEqualTo("0beb36d");
        assertThat(SystemController.version("0.1.0-SNAPSHOT", null)).isEqualTo("0.1.0-SNAPSHOT");
        // Outside git the plugin still writes git.properties, but without a commit ID.
        assertThat(SystemController.version("0.1.0-SNAPSHOT", new GitProperties(new Properties())))
                .isEqualTo("0.1.0-SNAPSHOT");
    }
}
