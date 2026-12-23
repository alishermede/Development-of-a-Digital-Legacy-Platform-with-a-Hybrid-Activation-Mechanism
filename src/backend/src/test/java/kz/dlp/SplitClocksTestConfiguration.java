package kz.dlp;

import kz.dlp.shared.clock.MutableBusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** With {@link ClockedTestConfiguration}: a business clock that a test can move ahead of the real one. */
@TestConfiguration(proxyBeanMethods = false)
public class SplitClocksTestConfiguration {

    @Bean
    @Primary
    MutableBusinessClock testBusinessClock(SecurityClock real) {
        return new MutableBusinessClock(real);
    }
}
