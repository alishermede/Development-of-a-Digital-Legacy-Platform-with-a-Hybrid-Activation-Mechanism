package kz.dlp;

import java.time.Instant;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A security clock that stands still until a test moves it, for the tests of capsules, persons and settings. They all
 * import the same configuration, so they share one application context; they only move the clock forward and every
 * test starts with its own owner at the current time. A whole run moves it by more than ten years, past January 2038:
 * a Telegram update, whose date is a 32-bit number, must not take its date from this clock.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ClockedTestConfiguration {

    @Bean
    @Primary
    MutableSecurityClock testSecurityClock() {
        return new MutableSecurityClock(Instant.parse("2026-12-24T09:00:00Z"));
    }
}
