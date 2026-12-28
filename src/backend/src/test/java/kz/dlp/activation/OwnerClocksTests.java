package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The owner's clock against a process that changes while a move is asked for (contract v0.9.0). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class OwnerClocksTests {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    OwnerClocks clocks;

    @Test
    void aProcessUnscheduledJustBeforeTheMoveIsRefusedAndNotMoved() {
        UUID owner = TestOwners.create(jdbc, clock.now()).id();
        jdbc.sql("""
                insert into activation_process (owner_id, state, activation_id, last_answer_at, due_event, due_at,
                                                updated_at)
                values (?, 'ACTIVE', ?, ?, 'SEND_SCHEDULED', ?, ?)""")
                .params(owner, UUID.randomUUID(), clock.now().atOffset(ZoneOffset.UTC),
                        clock.now().plus(Duration.ofDays(30)).atOffset(ZoneOffset.UTC),
                        clock.now().atOffset(ZoneOffset.UTC))
                .update();
        // Another request takes the schedule away after the owner asked for the move but before the move is made.
        clocks.beforeStep(() -> jdbc.sql("update activation_process set due_event = null, due_at = null"
                + " where owner_id = ?").param(owner).update());
        try {
            assertThatThrownBy(() -> clocks.advance(owner, 7)).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.code()).isEqualTo(OwnerClocks.NOTHING_SCHEDULED));
        } finally {
            clocks.beforeStep(() -> {
            });
        }

        assertThat(jdbc.sql("select count(*) from owner_clock where owner_id = ?").param(owner).query(Long.class)
                .single()).as("a refused move is not recorded").isZero();
    }
}
