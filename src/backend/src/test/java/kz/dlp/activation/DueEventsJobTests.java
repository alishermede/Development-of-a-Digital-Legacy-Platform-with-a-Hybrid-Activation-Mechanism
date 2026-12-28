package kz.dlp.activation;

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

/**
 * The periodic Quartz job runs by itself and processes a due event: the other tests switch it off and process events
 * themselves, so this one checks the wiring of the job.
 */
@SpringBootTest(properties = {"spring.quartz.auto-startup=true", "dl.activation.tick=100ms"})
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
// The running job must not outlive this class in the cache of test contexts: it would process the events of others.
@DirtiesContext
class DueEventsJobTests {

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    void theJobProcessesAnEventWhoseTimeHasCome() throws InterruptedException {
        UUID ownerId = TestOwners.create(jdbc, clock.now()).id();
        Instant past = clock.now().minus(Duration.ofMinutes(1));
        jdbc.sql("""
                insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash,
                                                due_event, due_at, updated_at)
                values (?, 'CHECK_IN_PENDING', 'FINAL', ?, ?, 'FINAL_EXPIRED', ?, ?)""")
                .params(ownerId, UUID.randomUUID(), TestOwners.bytes(32), OffsetDateTime.ofInstant(past, ZoneOffset.UTC),
                        OffsetDateTime.ofInstant(past, ZoneOffset.UTC))
                .update();
        String state = "";
        for (int attempt = 0; attempt < 100 && !state.equals("AWAITING_CONFIRMATION"); attempt++) {
            Thread.sleep(100);
            state = jdbc.sql("select state from activation_process where owner_id = ?").param(ownerId)
                    .query(String.class).single();
        }
        assertThat(state).isEqualTo("AWAITING_CONFIRMATION");
    }

    @Test
    void theJobNoticesThatItDidNotRun() throws InterruptedException {
        for (int attempt = 0; attempt < 100 && heartbeats() == 0; attempt++) {
            Thread.sleep(100);
        }
        assertThat(heartbeats()).as("the job leaves a heartbeat").isEqualTo(1);
        UUID ownerId = TestOwners.create(jdbc, clock.now()).id();
        Instant ends = clock.now().plus(Duration.ofHours(1));
        jdbc.sql("""
                insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash,
                                                due_event, due_at, updated_at)
                values (?, 'CHECK_IN_PENDING', 'FINAL', ?, ?, 'FINAL_EXPIRED', ?, now())""")
                .params(ownerId, UUID.randomUUID(), TestOwners.bytes(32),
                        OffsetDateTime.ofInstant(ends, ZoneOffset.UTC)).update();
        clock.tick(Duration.ofMinutes(20));
        Instant dueAt = ends;
        for (int attempt = 0; attempt < 100 && dueAt.equals(ends); attempt++) {
            Thread.sleep(100);
            dueAt = jdbc.sql("select due_at from activation_process where owner_id = ?").param(ownerId)
                    .query(OffsetDateTime.class).single().toInstant();
        }
        assertThat(dueAt).isEqualTo(ends.plus(Duration.ofMinutes(20)));
    }

    private int heartbeats() {
        return jdbc.sql("select count(*) from job_heartbeat").query(Integer.class).single();
    }
}
