package kz.dlp.activation;

import static java.time.Duration.ofDays;
import static java.time.Duration.ofHours;
import static java.time.Duration.ofMinutes;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import kz.dlp.activation.OwnerCase.Design;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The evaluation scenarios with a restart (verification plan, section 9.4): E8 with the periodic Quartz job running,
 * and E11. The application really stops and starts again ({@link RestartableServer}); the clock goes on meanwhile.
 */
class EvaluationRestartTests {

    private static final Instant START = Instant.parse("2026-12-24T09:00:00Z");
    private static final int INTERVAL = 7;
    /** NFR-REL-01: a timer fires no later than this after its due time, or after the start if that is later. */
    private static final Duration ALLOWED_DELAY = ofHours(1);
    /** The server comes back this long after a due time that passed while it was down. */
    private static final Duration DOWN_AFTER_DUE = ofMinutes(40);
    private static EvaluationResults results;

    @BeforeAll
    static void newResults() {
        results = new EvaluationResults("restarts.md");
    }

    // E8 and M6

    @Test
    void e8EveryTimerFiresOnceAfterARestart() throws InterruptedException {
        // This clock runs like a real one, so the measured delays are real time.
        MutableSecurityClock clock = MutableSecurityClock.running(START);
        try (RestartableServer server = new RestartableServer(clock, true)) {
            EvaluationServer running = server.start();
            running.begin();
            OwnerCase baseline = new OwnerCase(running, Design.BASELINE, INTERVAL);
            OwnerCase hybrid = new OwnerCase(running, Design.HYBRID, INTERVAL);
            List<OwnerCase> both = List.of(baseline, hybrid);
            Instant start = clock.now().atZone(EvaluationServer.ALMATY).with(EvaluationServer.CHECK_IN_TIME)
                    .toInstant();
            running.tickTo(start.plus(ofDays(7)));
            await(() -> both.stream().allMatch(owner -> sent(running, owner).size() == 1));

            // Down over the repeated check-in, due on day 9.
            server.stop();
            running.tickTo(start.plus(ofDays(9)).plus(DOWN_AFTER_DUE));
            Instant started = clock.now();
            EvaluationServer second = server.start();
            both.forEach(owner -> owner.on(second));
            await(() -> both.stream().allMatch(owner -> sent(second, owner).size() == 2));
            for (OwnerCase owner : both) {
                record("repeated check-in", owner.design, started, sent(second, owner).get(1));
            }

            // Down over the end of the final window, due on day 10 + 1:00.
            second.tickTo(start.plus(ofDays(10)));
            await(() -> both.stream().allMatch(owner -> sent(second, owner).size() == 3));
            Instant windowEnds = sent(second, hybrid).getLast().plus(OwnerCase.FINAL_WINDOW);
            server.stop();
            second.tickTo(windowEnds.plus(DOWN_AFTER_DUE));
            started = clock.now();
            EvaluationServer third = server.start();
            both.forEach(owner -> owner.on(third));
            await(() -> baseline.reached("RELEASED").size() == 1
                    && hybrid.reached("AWAITING_CONFIRMATION").size() == 1);
            record("end of the final window", Design.BASELINE, started, baseline.reached("RELEASED").getFirst());
            record("end of the final window", Design.HYBRID, started,
                    hybrid.reached("AWAITING_CONFIRMATION").getFirst());
            assertThat(baseline.recipientReads()).isEqualTo(baseline.text);

            // The waiting period of the hybrid; down over its second notice, due after 24 hours.
            hybrid.confirm(hybrid.trusted.get(0));
            hybrid.confirm(hybrid.trusted.get(1));
            Instant waiting = hybrid.reached("WAITING_PERIOD").getFirst();
            assertThat(notices(third, hybrid)).hasSize(1);
            server.stop();
            third.tickTo(waiting.plus(ofDays(1)).plus(DOWN_AFTER_DUE));
            started = clock.now();
            EvaluationServer fourth = server.start();
            hybrid.on(fourth);
            await(() -> notices(fourth, hybrid).size() == 2);
            record("daily notice of the waiting period", Design.HYBRID, started, notices(fourth, hybrid).get(1));
            for (int notice = 3; notice <= 7; notice++) {
                int expected = notice;
                fourth.tickTo(notices(fourth, hybrid).getLast().plus(ofDays(1)));
                await(() -> notices(fourth, hybrid).size() == expected);
            }

            // Down over the end of the waiting period.
            hybrid.assertNobodyCanRead();
            server.stop();
            fourth.tickTo(waiting.plus(ofDays(7)).plus(DOWN_AFTER_DUE));
            started = clock.now();
            EvaluationServer fifth = server.start();
            both.forEach(owner -> owner.on(fifth));
            await(() -> !hybrid.reached("RELEASED").isEmpty());
            record("end of the waiting period", Design.HYBRID, started, hybrid.reached("RELEASED").getFirst());
            assertThat(hybrid.recipientReads()).isEqualTo(hybrid.text);

            // A day later the job has run many times: still one of each step, in the history and in the messages.
            fifth.tickTo(clock.now().plus(ofDays(1)));
            Thread.sleep(500);
            assertThat(transitions(baseline)).containsExactly("ACTIVE", "CHECK_IN_PENDING", "AWAITING_CONFIRMATION",
                    "RELEASED");
            assertThat(transitions(hybrid)).containsExactly("ACTIVE", "CHECK_IN_PENDING", "AWAITING_CONFIRMATION",
                    "WAITING_PERIOD", "RELEASED");
            for (OwnerCase owner : both) {
                assertThat(sent(fifth, owner)).hasSize(3);
                assertThat(Stream.of("вы на связи?", "напоминаем", "последняя проверка").map(text ->
                        fifth.channels().to(owner.phone).stream().filter(m -> m.text().contains(text)).count()))
                        .as("one SMS of each step").containsExactly(1L, 1L, 1L);
            }
            assertThat(notices(fifth, hybrid)).hasSize(7);
            assertThat(fifth.channels().to(hybrid.email)).as("one email for each notice").hasSize(7);
            assertThat(fifth.channels().to(Long.toString(hybrid.trusted.get(2).telegramUserId())))
                    .as("asked once").hasSize(1);
            assertThat(fifth.channels().to(Long.toString(hybrid.recipient.telegramUserId())))
                    .as("the recipient is told once").hasSize(1);
        }
    }

    /**
     * A server that is down much longer than an hour past a due time. What the engine then does is only recorded, not
     * claimed to be right: the owner could neither be warned, nor answer, nor cancel in that time (findings 2 and 3 of
     * the report). What must hold in any case is that no step happens twice.
     */
    @Test
    void e8ADowntimeLongerThanTheWaitingPeriodIsRecorded() {
        MutableSecurityClock clock = new MutableSecurityClock(START);
        try (RestartableServer server = new RestartableServer(clock, false)) {
            EvaluationServer running = server.start();
            running.begin();
            OwnerCase owner = new OwnerCase(running, Design.HYBRID, INTERVAL);
            Instant asked = owner.day(10).plus(ofHours(1));
            running.moveTo(asked);
            owner.confirm(owner.trusted.get(0));
            owner.confirm(owner.trusted.get(1));
            EvaluationServer restarted = restartAt(server, running, asked.plus(ofDays(8)), owner);
            List<Instant> notices = notices(restarted, owner);
            assertThat(notices).doesNotHaveDuplicates();
            assertThat(owner.reached("RELEASED").size()).isLessThanOrEqualTo(1);
            results.row("E8 down for 8 days from the start of the waiting period", Design.HYBRID,
                    "notices at " + notices.stream().map(owner::elapsed).toList() + ", releases at "
                            + owner.reached("RELEASED").stream().map(owner::elapsed).toList());
        }
    }

    /** As above, for the hour in which the owner may answer the final check-in. */
    @Test
    void e8ADowntimeOverTheWholeFinalWindowIsRecorded() {
        MutableSecurityClock clock = new MutableSecurityClock(START);
        try (RestartableServer server = new RestartableServer(clock, false)) {
            EvaluationServer running = server.start();
            running.begin();
            OwnerCase baseline = new OwnerCase(running, Design.BASELINE, INTERVAL);
            OwnerCase hybrid = new OwnerCase(running, Design.HYBRID, INTERVAL);
            running.moveTo(hybrid.day(10));
            EvaluationServer restarted = restartAt(server, running, hybrid.day(10).plus(ofHours(5)), baseline,
                    hybrid);
            for (OwnerCase owner : List.of(baseline, hybrid)) {
                assertThat(sent(restarted, owner)).doesNotHaveDuplicates();
                results.row("E8 down from the final check-in for 5 hours", owner.design, "check-ins at "
                        + sent(restarted, owner).stream().map(owner::elapsed).toList() + ", then " + owner.state()
                        + " at " + owner.elapsed(clock.now()));
            }
        }
    }

    // E11 and M12

    @Test
    void e11AllOwnerChannelsFailInTheWaitingPeriod() {
        MutableSecurityClock clock = new MutableSecurityClock(START);
        try (RestartableServer server = new RestartableServer(clock, false)) {
            EvaluationServer running = server.start();
            running.begin();
            OwnerCase cancels = new OwnerCase(running, Design.HYBRID, INTERVAL);
            OwnerCase staysAway = new OwnerCase(running, Design.HYBRID, INTERVAL);
            List<OwnerCase> both = List.of(cancels, staysAway);
            Instant asked = cancels.day(10).plus(ofHours(1));
            running.moveTo(asked);
            for (OwnerCase owner : both) {
                owner.confirm(owner.trusted.get(0));
                owner.confirm(owner.trusted.get(1));
                assertThat(waitingEnd(owner)).isEqualTo(asked.plus(ofDays(7)));
            }
            running.moveTo(asked.plus(ofDays(2)));
            for (OwnerCase owner : both) {
                running.channels().outage.addAll(List.of(owner.phone, owner.email, Long.toString(owner.telegram)));
            }
            running.moveTo(asked.plus(ofDays(4)));
            both.forEach(EvaluationRestartTests::assertPaused);

            server.stop();
            running.tickTo(asked.plus(ofDays(5)));
            EvaluationServer restarted = server.start();
            both.forEach(owner -> owner.on(restarted));
            both.forEach(EvaluationRestartTests::assertPaused);
            restarted.moveTo(asked.plus(ofDays(10)));
            for (OwnerCase owner : both) {
                assertPaused(owner);
                assertThat(owner.reached("RELEASED")).as("three days after the old deadline").isEmpty();
                owner.assertNobodyCanRead();
            }

            restarted.tickTo(asked.plus(ofDays(10)).plus(ofMinutes(30)));
            restarted.channels().outage.clear();
            Instant fresh = asked.plus(ofDays(10)).plus(ofHours(1));
            restarted.moveTo(fresh);
            for (OwnerCase owner : both) {
                assertThat(notices(restarted, owner).getLast()).as("a fresh notice").isEqualTo(fresh);
                assertThat(waitingEnd(owner)).as("the full waiting period").isEqualTo(fresh.plus(ofDays(7)));
                assertThat(owner.activation().path("deliveryFault").asBoolean()).isFalse();
            }
            restarted.moveTo(fresh.plus(ofDays(3)));
            cancels.cancel();
            restarted.moveTo(fresh.plus(ofDays(7)).minusSeconds(1));
            assertThat(staysAway.reached("RELEASED")).isEmpty();
            staysAway.assertNobodyCanRead();
            restarted.moveTo(fresh.plus(ofDays(7)));
            assertThat(staysAway.reached("RELEASED")).containsExactly(fresh.plus(ofDays(7)));
            restarted.moveTo(fresh.plus(ofDays(60)));
            assertThat(cancels.reached("RELEASED")).isEmpty();
            cancels.assertNobodyCanRead();
            results.row("E11", Design.HYBRID, "old deadline " + cancels.elapsed(asked.plus(ofDays(7)))
                    + " passed without a release, across a restart; recovery notice at " + cancels.elapsed(fresh)
                    + ", new deadline " + cancels.elapsed(fresh.plus(ofDays(7)))
                    + "; the owner who cancelled: no release; the owner who stayed away: released at "
                    + staysAway.elapsed(staysAway.reached("RELEASED").getFirst()));
        }
    }

    // Helpers

    /** Stops the server, starts it at this time and lets it do what the job does in its first second. */
    private static EvaluationServer restartAt(RestartableServer server, EvaluationServer running, Instant time,
            OwnerCase... owners) {
        server.stop();
        running.tickTo(time);
        EvaluationServer restarted = server.start();
        for (OwnerCase owner : owners) {
            owner.on(restarted);
        }
        restarted.dueEvents().processDue();
        return restarted;
    }

    private static void assertPaused(OwnerCase owner) {
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
    }

    private static Instant waitingEnd(OwnerCase owner) {
        return OffsetDateTime.parse(owner.activation().path("waitingPeriodEndsAt").asString()).toInstant();
    }

    /** One step after a restart: its time in the history against the start of the application, both on one clock. */
    private static void record(String step, Design design, Instant started, Instant fired) {
        Duration delay = Duration.between(started, fired);
        assertThat(delay).as(step).isBetween(Duration.ZERO, ALLOWED_DELAY);
        results.row("E8 " + step, design, String.format(Locale.ROOT, "once, %.1f", delay.toMillis() / 1000.0)
                + " s after the start of the application began");
    }

    /** The times of the check-ins that Telegram accepted, from the history. */
    private static List<Instant> sent(EvaluationServer server, OwnerCase owner) {
        return history(server, owner, "CHECK_IN_SENT", "TELEGRAM");
    }

    /** The times of the waiting-period notices that the mail server accepted, from the history. */
    private static List<Instant> notices(EvaluationServer server, OwnerCase owner) {
        return history(server, owner, "NOTICE_SENT", "EMAIL");
    }

    private static List<Instant> history(EvaluationServer server, OwnerCase owner, String type, String channel) {
        return server.store().history(owner.id, null, 10_000).reversed().stream()
                .filter(event -> type.equals(event.type()) && channel.equals(event.channel())
                        && "ACCEPTED".equals(event.result()))
                .map(ActivationStore.Audit::at).toList();
    }

    private static List<String> transitions(OwnerCase owner) {
        return owner.history().stream().filter(event -> "STATE_CHANGED".equals(event.type()))
                .map(ActivationStore.Audit::to).toList();
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        for (int attempt = 0; attempt < 300 && !condition.getAsBoolean(); attempt++) {
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).as("the job reached this step within 30 seconds").isTrue();
    }
}
