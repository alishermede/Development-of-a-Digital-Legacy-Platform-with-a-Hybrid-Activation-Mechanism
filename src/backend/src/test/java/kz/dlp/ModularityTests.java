package kz.dlp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;

/** Module boundaries of the backend (section 7.3). Runs without a Spring context. */
class ModularityTests {

    static final ApplicationModules MODULES = ApplicationModules.of(Application.class);

    @Test
    void modulesHaveNoCyclesAndUseOnlyPublicApi() {
        MODULES.verify();
    }

    @Test
    void modulesMatchTheArchitecture() {
        assertThat(MODULES.stream().map(ApplicationModule::getIdentifier).map(Object::toString))
                .containsExactlyInAnyOrder("contract", "shared", "auth", "capsules", "trust", "shares",
                        "activation", "notifications", "telegram", "audit");
    }
}
