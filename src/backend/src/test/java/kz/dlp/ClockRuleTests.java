package kz.dlp;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import org.junit.jupiter.api.Test;

/** ADR 0003: time is read only through BusinessClock or SecurityClock. */
class ClockRuleTests {

    /** The one class allowed to read the system clock. */
    static final String SYSTEM_CLOCK_OWNER = "kz.dlp.shared.clock.SystemSecurityClock";

    static final DescribedPredicate<JavaAccess<?>> READS_SYSTEM_CLOCK = new DescribedPredicate<>(
            "read the system clock (now() without a Clock, System.currentTimeMillis(), Clock.system*(), new Date())") {
        @Override
        public boolean test(JavaAccess<?> access) {
            JavaClass owner = access.getTargetOwner();
            String name = access.getTarget().getName();
            String descriptor = access.getTarget().getFullName();
            if (owner.getPackageName().equals("java.time") && name.equals("now")) {
                return !descriptor.contains(Clock.class.getName());
            }
            if (owner.isEquivalentTo(Clock.class)) {
                return name.startsWith("system");
            }
            if (owner.isEquivalentTo(System.class)) {
                return name.equals("currentTimeMillis");
            }
            if (owner.isEquivalentTo(Date.class)) {
                return name.equals("<init>") && descriptor.endsWith("()");
            }
            return false;
        }
    };

    static final ArchRule RULE = noClasses()
            .that().doNotHaveFullyQualifiedName(SYSTEM_CLOCK_OWNER)
            .should().accessTargetWhere(READS_SYSTEM_CLOCK)
            .because("time must come from BusinessClock or SecurityClock (ADR 0003)");

    @Test
    void productionCodeUsesTheTwoClocks() {
        JavaClasses production = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("kz.dlp");

        RULE.check(production);
    }

    @Test
    void ruleCatchesEveryWayToReadTheSystemClock() {
        JavaClasses fixture = new ClassFileImporter().importClasses(ReadsSystemClock.class);

        assertThat(RULE.evaluate(fixture).getFailureReport().getDetails()).hasSize(5);
    }

    @Test
    void ruleAllowsAnInjectedClock() {
        JavaClasses fixture = new ClassFileImporter().importClasses(UsesInjectedClock.class);

        assertThat(RULE.evaluate(fixture).hasViolation()).isFalse();
    }

    @SuppressWarnings("unused")
    static class ReadsSystemClock {
        void read() {
            Instant.now();
            LocalDate.now(ZoneId.of("Asia/Almaty"));
            System.currentTimeMillis();
            Clock.systemUTC();
            new Date();
        }
    }

    @SuppressWarnings("unused")
    static class UsesInjectedClock {
        void read(Clock clock) {
            Instant.now(clock);
            LocalDate.now(clock);
            new Date(0L);
        }
    }
}
