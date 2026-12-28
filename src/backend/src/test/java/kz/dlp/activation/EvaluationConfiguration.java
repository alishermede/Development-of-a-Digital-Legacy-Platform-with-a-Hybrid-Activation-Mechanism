package kz.dlp.activation;

import kz.dlp.shared.clock.SecurityClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/** The baseline next to the real engine, and recorded channels, for the evaluation scenarios. */
@TestConfiguration(proxyBeanMethods = false)
@Import(BaselineConfirmations.class)
class EvaluationConfiguration {

    @Bean
    @Primary
    RecordedChannels recordedChannels(SecurityClock clock) {
        return new RecordedChannels(clock);
    }
}
