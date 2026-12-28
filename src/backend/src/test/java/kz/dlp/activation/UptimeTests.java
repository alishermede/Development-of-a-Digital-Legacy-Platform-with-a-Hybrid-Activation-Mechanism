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
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.data.OwnerLock;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The heartbeat of the activation job (section 13.4, AR-4): the time during which the server did not run is given back
 * to the windows that were open. {@code run()} is one run of the job; {@code down()} is an outage.
 */
@SpringBootTest
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class UptimeTests {

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Uptime uptime;

    @Autowired
    DueEvents dueEvents;

    @Autowired
    ActivationStore store;

    @Autowired
    OwnerLock owners;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    BusinessClock business;

    UUID owner;

    @BeforeEach
    void anOwner() {
        jdbc.sql("delete from activation_process").update();
        owner = TestOwners.create(jdbc, clock.now()).id();
        run();
    }

    @Test
    void theFinalWindowKeepsTheMinutesOfAnOutageThatEndsWithinAnHourAfterIt() {
        // The case of limit-final-window-unheard.txt: down from 10:01 to 11:55, and the window ends at 11:00.
        Instant sent = clock.now();
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", sent.plus(Duration.ofHours(1)), null);
        clock.tick(Duration.ofMinutes(1));
        run();
        down(Duration.ofMinutes(114));
        assertThat(state()).as("the owner had one minute to answer").isEqualTo("CHECK_IN_PENDING");
        assertThat(find().dueAt()).isEqualTo(sent.plus(Duration.ofHours(1)).plus(Duration.ofMinutes(114)));

        up(Duration.ofMinutes(58));
        assertThat(state()).isEqualTo("CHECK_IN_PENDING");
        up(Duration.ofMinutes(2));
        assertThat(state()).as("a full hour of a running server without an answer").isEqualTo("AWAITING_CONFIRMATION");
    }

    @Test
    void anOutageInsideTheFinalWindowMakesItLonger() {
        Instant ends = clock.now().plus(Duration.ofHours(1));
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", ends, null);
        down(Duration.ofMinutes(20));
        assertThat(find().dueAt()).isEqualTo(ends.plus(Duration.ofMinutes(20)));
    }

    @Test
    void aLateEndOfTheFinalWindowStillSendsTheFinalCheckInAgain() {
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", clock.now().plus(Duration.ofHours(1)), null);
        down(Duration.ofHours(5));
        assertThat(find().dueEvent()).as("rule 4 of section 13.4").isEqualTo("SEND_FINAL");
    }

    @Test
    void aWaitingPeriodOfOneDayDoesNotEndWhenTheServerWasDownForAllOfIt() {
        // Down right after the start, back 59 minutes after the end: it was released before.
        Instant ends = clock.now().plus(Duration.ofDays(1));
        process("WAITING_PERIOD", null, "WAITING_END", ends, ends);
        Duration outage = Duration.ofDays(1).plusMinutes(59);
        down(outage);
        assertThat(state()).isEqualTo("WAITING_PERIOD");
        assertThat(find().waitingEndsAt()).as("the whole day again").isEqualTo(ends.plus(outage));
    }

    @Test
    void anOutageLongerThanAnHourTellsTheOwnerTheNewEndAtOnce() {
        Instant ends = clock.now().plus(Duration.ofDays(5));
        process("WAITING_PERIOD", null, "WAITING_NOTICE", clock.now().plus(Duration.ofHours(20)), ends);
        down(Duration.ofHours(3), false);
        ActivationStore.Process resumed = find();
        assertThat(resumed.waitingEndsAt()).isEqualTo(ends.plus(Duration.ofHours(3)));
        assertThat(resumed.dueEvent()).isEqualTo("WAITING_NOTICE");
        assertThat(resumed.dueAt()).isEqualTo(clock.now());
    }

    @Test
    void aShortOutageOnTheLastDayMovesTheReleaseWithoutANewNotice() {
        Instant ends = clock.now().plus(Duration.ofHours(6));
        process("WAITING_PERIOD", null, "WAITING_END", ends, ends);
        down(Duration.ofMinutes(40));
        assertThat(find().dueEvent()).isEqualTo("WAITING_END");
        assertThat(find().dueAt()).isEqualTo(ends.plus(Duration.ofMinutes(40)));
        assertThat(find().waitingEndsAt()).isEqualTo(find().dueAt());
    }

    @Test
    void aPausedWaitingPeriodStaysAsItIs() {
        Instant retry = clock.now().plus(Duration.ofHours(1));
        Instant ends = clock.now().plus(Duration.ofDays(3));
        process("WAITING_PERIOD", null, "WAITING_NOTICE", retry, ends);
        jdbc.sql("update activation_process set waiting_paused = true").update();
        down(Duration.ofMinutes(30));
        assertThat(find().dueAt()).as("an accepted notice starts the full period anyway").isEqualTo(retry);
        assertThat(find().waitingEndsAt()).isEqualTo(ends);
    }

    @Test
    void theWindowOfAReportIsLongerByTheOutage() {
        Instant ends = clock.now().plus(Duration.ofHours(24));
        process("AWAITING_CONFIRMATION", null, "REPORT_EXPIRED", ends, null);
        down(Duration.ofHours(10));
        assertThat(find().dueAt()).isEqualTo(ends.plus(Duration.ofHours(10)));
    }

    @Test
    void scheduledCheckInsDoNotMove() {
        Instant due = clock.now().plus(Duration.ofDays(2));
        process("ACTIVE", null, "SEND_SCHEDULED", due, null);
        down(Duration.ofHours(10));
        assertThat(find().dueAt()).isEqualTo(due);
    }

    @Test
    void aRestartWithinAMinuteChangesNothing() {
        Instant ends = clock.now().plus(Duration.ofHours(1));
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", ends, null);
        down(Duration.ofSeconds(60));
        assertThat(find().dueAt()).isEqualTo(ends);
    }

    @Test
    void aRunThatTakesLongIsNoOutage() {
        Instant ends = clock.now().plus(Duration.ofHours(1));
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", ends, null);
        // Here the timer goes on with the clock: the channels answer slowly, and the web server works meanwhile.
        var slow = new Uptime(jdbc, store, owners, transaction, business, clock,
                () -> Duration.between(Instant.EPOCH, clock.now()).toNanos());
        for (int i = 0; i < 5; i++) {
            slow.resume();
            clock.tick(Duration.ofMinutes(3));
            slow.beat();
        }
        uptime.resume();
        assertThat(find().dueAt()).isEqualTo(ends);
    }

    /** The computer slept or the virtual machine was frozen while the job was at work. */
    @Test
    void aPauseInTheMiddleOfARunIsAnOutage() {
        Instant ends = clock.now().plus(Duration.ofHours(1));
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", ends, null);
        uptime.resume();
        clock.tick(Duration.ofMinutes(20));
        uptime.beat();
        uptime.resume();
        assertThat(find().dueAt()).isEqualTo(ends.plus(Duration.ofMinutes(20)));
    }

    @Test
    void aClockThatWentBackIsNoOutage() {
        clock.tick(Duration.ofHours(2));
        run();
        clock.tick(Duration.ofHours(-2));
        run();
        Instant ends = clock.now().plus(Duration.ofHours(1));
        process("CHECK_IN_PENDING", "FINAL", "FINAL_EXPIRED", ends, null);
        down(Duration.ofMinutes(5));
        assertThat(find().dueAt()).as("counted from the corrected time").isEqualTo(ends.plus(Duration.ofMinutes(5)));
    }

    private void run() {
        uptime.resume();
        dueEvents.processDue();
        uptime.beat();
    }

    private void down(Duration outage) {
        down(outage, true);
    }

    private void down(Duration outage, boolean processed) {
        clock.tick(outage);
        if (processed) {
            run();
        } else {
            uptime.resume();
        }
    }

    /** The job runs every ten seconds of this time. */
    private void up(Duration time) {
        for (long i = 0; i < time.toSeconds() / 10; i++) {
            clock.tick(Duration.ofSeconds(10));
            run();
        }
    }

    private ActivationStore.Process find() {
        return store.find(owner);
    }

    private String state() {
        return find().state();
    }

    private void process(String state, @Nullable String stage, String dueEvent, Instant dueAt,
            @Nullable Instant waitingEndsAt) {
        jdbc.sql("""
                insert into activation_process (owner_id, state, stage, activation_id, check_in_token_hash, due_event,
                                                due_at, waiting_ends_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, now())""")
                .params(owner, state, stage, UUID.randomUUID(), stage == null ? null : TestOwners.bytes(32), dueEvent,
                        utc(dueAt), waitingEndsAt == null ? null : utc(waitingEndsAt)).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
