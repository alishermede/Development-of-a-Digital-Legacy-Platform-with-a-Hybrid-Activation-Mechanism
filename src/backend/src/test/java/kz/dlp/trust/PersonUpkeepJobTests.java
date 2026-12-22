package kz.dlp.trust;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;

/** The periodic job on persons runs by itself; the other tests switch it off, so this one checks its wiring. */
@SpringBootTest(properties = {"spring.quartz.auto-startup=true", "dl.persons.tick=100ms"})
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
// The running job must not outlive this class in the cache of test contexts: it would erase the persons of others.
@DirtiesContext
class PersonUpkeepJobTests {

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    void theJobErasesAnExpiredInvitation() throws InterruptedException {
        UUID ownerId = TestOwners.create(jdbc, clock.now()).id();
        UUID personId = UUID.randomUUID();
        jdbc.sql("""
                insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation,
                                    invitation_token_hash, invitation_expires_at, created_at)
                values (?, ?, 'Aigerim', '+77011234567', true, false, 'SENT', ?, ?, ?)""")
                .params(personId, ownerId, TestOwners.bytes(32), utc(clock.now().minus(Duration.ofMinutes(1))),
                        utc(clock.now().minus(Duration.ofDays(14)))).update();
        boolean erased = false;
        for (int attempt = 0; attempt < 100 && !erased; attempt++) {
            Thread.sleep(100);
            erased = jdbc.sql("select name is null and phone is null from person where id = ?").param(personId)
                    .query(Boolean.class).single();
        }
        assertThat(erased).isTrue();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
