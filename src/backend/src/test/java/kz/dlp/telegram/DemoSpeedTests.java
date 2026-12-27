package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.contract.api.DevApi;
import kz.dlp.contract.model.DemoClockAdvance;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.clock.DueEventProcessor;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/**
 * The accelerated business clock and late events (section 13.4): neither the ticks of the job at the speed of the demo
 * nor a move of {@code /dev/clock/advance} may look like a server that was down.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"dl.demo.dev-port=0",
        "dl.demo.token=test-only-demo-token-0123456789abcdef", "dl.web.origins=https://stand.example.kz"})
@ActiveProfiles("demo")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, TelegramTestConfiguration.class})
class DemoSpeedTests {

    /** The job runs every second of real time (dl.activation.tick). */
    private static final Duration TICK = Duration.ofSeconds(1);

    @Autowired
    MutableSecurityClock real;

    @Autowired
    DemoBusinessClock business;

    @Autowired
    DueEventProcessor dueEvents;

    @Autowired
    DevApi dev;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TelegramTestConfiguration.RecordingGateway telegram;

    UUID owner;

    @BeforeEach
    void anOwner() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("delete from confirmation_request").update();
        business.setSpeed(BigDecimal.valueOf(8640));
        owner = TestOwners.create(jdbc, real.now(), "Алексей").id();
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(owner, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)).update();
        jdbc.sql("""
                insert into activation_settings (owner_id, check_in_interval_days, check_in_time, time_zone, sms,
                                                 telegram, k, waiting_period_days, updated_at)
                values (?, 1, '10:00', 'Asia/Almaty', false, true, 1, 7, now())""").param(owner).update();
        telegram.sent.clear();
    }

    @ParameterizedTest
    @ValueSource(ints = {8640, 600, 86400})
    void theJobWalksThroughTheWaitingPeriodWithoutARestart(int speed) {
        business.setSpeed(BigDecimal.valueOf(speed));
        Duration step = TICK.multipliedBy(speed);
        Instant end = waiting();
        // A day is a whole number of ticks: without this shift every event would fall exactly on a tick.
        real.tick(Duration.ofMillis(900));
        while (business.now().isBefore(end)) {
            assertThat(state()).isEqualTo("WAITING_PERIOD");
            real.tick(TICK);
            dueEvents.processDue();
        }
        assertThat(state()).isEqualTo("RELEASED");
        assertThat(Duration.between(end, business.now())).isLessThanOrEqualTo(step);
    }

    @Test
    void theJobWalksThroughTheCheckInsWithoutExtraDays() {
        // Sent at noon: 10:00 of the next day is less than 23 hours away, but the shortest demo window of 36 hours
        // already covers a full day, so the final check-in must not move by one more day.
        Instant due = checkIn("SCHEDULED", "SEND_REPEATED");
        Instant latest = due.plus(business.minimumWindow().multipliedBy(2)).plus(TICK.multipliedBy(3 * 8640));
        real.tick(Duration.ofMillis(900));
        while (!state().equals("AWAITING_CONFIRMATION")) {
            assertThat(business.now()).isBeforeOrEqualTo(latest);
            real.tick(TICK);
            dueEvents.processDue();
        }
        assertThat(telegram.sent).as("one repeated and one final check-in").hasSize(2);
    }

    @Test
    void anAdvanceStopsAtEveryEventAndReleasesAfterOneWaitingPeriod() {
        Instant end = waiting();
        dev.advanceDemoClock(new DemoClockAdvance("P8D"));
        assertThat(state()).isEqualTo("RELEASED");
        assertThat(telegram.sent).as("the notices of days 1 to 6").hasSize(6);
        assertThat(released()).isBetween(end, end.plus(Duration.ofDays(1)));
    }

    @Test
    void anAdvanceProcessesTheEventsOfOtherOwnersAtTheirTimesWhenOneAlwaysFails() {
        business.setSpeed(BigDecimal.ONE);
        Instant end = waiting();
        UUID failing = TestOwners.failing(jdbc, real.now(), business.now().plus(Duration.ofHours(30)));
        try {
            dev.advanceDemoClock(new DemoClockAdvance("P8D"));
            assertThat(state()).isEqualTo("RELEASED");
            assertThat(telegram.sent).as("the notices of days 1 to 6").hasSize(6);
            assertThat(released()).isBetween(end, end.plus(Duration.ofMinutes(1)));
        } finally {
            jdbc.sql("delete from owner where id = ?").param(failing).update();
        }
    }

    @Test
    void anAdvanceWalksThroughTheCheckIns() {
        checkIn("SCHEDULED", "SEND_REPEATED");
        dev.advanceDemoClock(new DemoClockAdvance("P6D"));
        assertThat(state()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(telegram.sent).hasSize(2);
    }

    /** The waiting period of 7 days started now with an accepted notice; its end. */
    private Instant waiting() {
        Instant now = business.now();
        Instant end = now.plus(Duration.ofDays(7));
        jdbc.sql("""
                insert into activation_process (owner_id, state, activation_id, due_event, due_at, waiting_ends_at,
                                                updated_at)
                values (?, 'WAITING_PERIOD', ?, 'WAITING_NOTICE', ?, ?, now())""")
                .params(owner, UUID.randomUUID(), utc(now.plus(Duration.ofDays(1))), utc(end)).update();
        return end;
    }

    private Instant checkIn(String stage, String event) {
        ZoneId zone = ZoneId.of("Asia/Almaty");
        Instant due = business.now().atZone(zone).toLocalDate().plusDays(1).atTime(12, 0).atZone(zone).toInstant();
        jdbc.sql("""
                insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash, due_event,
                                                due_at, updated_at)
                values (?, 'CHECK_IN_PENDING', ?, ?, ?, ?, ?, now())""")
                .params(owner, stage, UUID.randomUUID(), TestOwners.bytes(32), event, utc(due)).update();
        return due;
    }

    private Instant released() {
        return jdbc.sql("select at from audit_event where owner_id = ? and to_state = 'RELEASED'")
                .param(owner).query(OffsetDateTime.class).single().toInstant();
    }

    private String state() {
        return jdbc.sql("select state from activation_process where owner_id = ?").param(owner).query(String.class)
                .single();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
