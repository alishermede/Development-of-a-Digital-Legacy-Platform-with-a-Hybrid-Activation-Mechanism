package kz.dlp.shared.clock;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ClockConfigurationTests {

    final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ClockConfiguration.class);

    @Test
    void outsideDemoBusinessTimeIsRealTime() {
        runner.run(context -> {
            BusinessClock business = context.getBean(BusinessClock.class);
            assertThat(business.demo()).isFalse();
            assertThat(business).isInstanceOf(RealBusinessClock.class);
            assertThat(context.getBean(SecurityClock.class)).isInstanceOf(SystemSecurityClock.class);
        });
    }

    @Test
    void demoProfileAcceleratesOnlyBusinessTime() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("demo"))
                .run(context -> {
                    assertThat(context.getBean(BusinessClock.class)).isInstanceOf(DemoBusinessClock.class);
                    assertThat(context.getBean(DemoBusinessClock.class).speed()).isEqualByComparingTo("8640");
                    assertThat(context.getBean(SecurityClock.class)).isInstanceOf(SystemSecurityClock.class);
                });
    }
}
