package kz.dlp.shared.clock;

import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    @Bean
    SecurityClock securityClock() {
        return new SystemSecurityClock();
    }

    @Bean
    @Profile("!demo")
    BusinessClock businessClock(SecurityClock securityClock) {
        return new RealBusinessClock(securityClock);
    }

    @Bean
    @Profile("demo")
    DemoBusinessClock demoBusinessClock(SecurityClock securityClock,
            @Value("${dl.demo.clock-speed:8640}") BigDecimal speed) {
        return new DemoBusinessClock(securityClock, speed);
    }
}
