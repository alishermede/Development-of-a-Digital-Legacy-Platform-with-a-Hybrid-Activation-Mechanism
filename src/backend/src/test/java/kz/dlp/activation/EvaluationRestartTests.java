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
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import kz.dlp.activation.OwnerCase.Design;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
        results = new EvaluationResults("restarts.md", "Step", "Design", "Measured");
    }

    // E8 and M6

    @Test
    void e8EveryTimerFiresOnceAfterARestart() throws Exception {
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

            // Down for the whole final window, day 10 to 10 + 1:00, and 40 minutes more: the window is open again for as
            // long as the server was down (section 13.4).
            second.tickTo(start.plus(ofDays(10)));
            await(() -> both.stream().allMatch(owner -> sent(second, owner).size() == 3));
            Instant windowEnds = sent(second, hybrid).getLast().plus(OwnerCase.FINAL_WINDOW);
            server.stop();
            second.tickTo(windowEnds.plus(DOWN_AFTER_DUE));
            started = clock.now();
            EvaluationServer third = server.start();
            both.forEach(owner -> owner.on(third));
            await(() -> both.stream().allMatch(owner -> dueAt(third, owner).isAfter(windowEnds)));
            for (OwnerCase owner : both) {
                assertThat(owner.state()).as("nobody is asked, nothing is released").isEqualTo("CHECK_IN_PENDING");
                assertThat(dueAt(third, owner)).as("the length of the outage later").isBetween(
                        windowEnds.plus(OwnerCase.FINAL_WINDOW).plus(DOWN_AFTER_DUE).minusSeconds(5),
                        windowEnds.plus(OwnerCase.FINAL_WINDOW).plus(DOWN_AFTER_DUE).plusSeconds(30));
            }
            Instant longerWindowEnds = dueAt(third, hybrid);
            started = longerWindowEnds;
            server.passes(longerWindowEnds);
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
            // The period ends a day and 40 minutes later than planned, so there is an eighth notice.
            assertThat(waitingEnd(hybrid)).isBetween(waiting.plus(ofDays(8)).plus(DOWN_AFTER_DUE).minusSeconds(5),
                    waiting.plus(ofDays(8)).plus(DOWN_AFTER_DUE).plusSeconds(30));
            for (int notice = 3; notice <= 8; notice++) {
                int expected = notice;
                server.passes(notices(fourth, hybrid).getLast().plus(ofDays(1)));
                await(() -> notices(fourth, hybrid).size() == expected);
            }

            // Down over the end of the waiting period: the owner is told the new end, and only then it is released.
            hybrid.assertNobodyCanRead();
            Instant firstEnd = waitingEnd(hybrid);
            server.stop();
            fourth.tickTo(firstEnd.plus(DOWN_AFTER_DUE));
            EvaluationServer fifth = server.start();
            both.forEach(owner -> owner.on(fifth));
            await(() -> notices(fifth, hybrid).size() == 9);
            hybrid.assertNobodyCanRead();
            Instant lastEnd = waitingEnd(hybrid);
            assertThat(lastEnd).isAfter(firstEnd.plus(ofDays(1)));
            started = lastEnd;
            server.passes(lastEnd);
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
            assertThat(notices(fifth, hybrid)).hasSize(9);
            assertThat(fifth.channels().to(hybrid.email))
                    .as("one email for the first confirmation and one for each notice").hasSize(10);
            assertThat(fifth.channels().to(Long.toString(hybrid.trusted.get(2).telegramUserId())))
                    .as("asked once").hasSize(1);
            assertThat(fifth.channels().to(Long.toString(hybrid.recipient.telegramUserId())))
                    .as("the recipient is told once").hasSize(1);
        }
    }

    /**
     * The server is down for longer than the whole waiting period. The owner could neither be warned nor cancel in that
     * time, so it does not count: a fresh notice, and the full waiting period from there (section 13.4).
     */
    @Test
    void e8ADowntimeLongerThanTheWaitingPeriodStartsItAgain() {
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

            Instant back = asked.plus(ofDays(8));
            EvaluationServer restarted = restartAt(server, running, back, cancels, staysAway);
            Instant end = back.plus(ofDays(7));
            for (OwnerCase owner : both) {
                assertThat(owner.state()).isEqualTo("WAITING_PERIOD");
                assertThat(notices(restarted, owner)).containsExactly(asked, back);
                assertThat(waitingEnd(owner)).as("the full waiting period").isEqualTo(end);
                owner.assertNobodyCanRead();
            }
            restarted.moveTo(back.plus(ofDays(3)));
            cancels.cancel();
            restarted.moveTo(end.minusSeconds(1));
            assertThat(staysAway.reached("RELEASED")).isEmpty();
            staysAway.assertNobodyCanRead();
            restarted.moveTo(end);
            assertThat(staysAway.reached("RELEASED")).containsExactly(end);
            assertThat(staysAway.recipientReads()).isEqualTo(staysAway.text);
            assertThat(notices(restarted, staysAway)).as("one before the downtime, seven after it").hasSize(8)
                    .doesNotHaveDuplicates();
            restarted.moveTo(end.plus(ofDays(60)));
            assertThat(cancels.reached("RELEASED")).isEmpty();
            cancels.assertNobodyCanRead();
            results.row("E8 down for 8 days from the start of the waiting period", Design.HYBRID,
                    "notices at " + staysAway.elapsed(asked) + " and " + staysAway.elapsed(back) + ", then every day; "
                            + "the owner who cancelled 3 days after the restart: no release; the owner who stayed away: "
                            + "released at " + staysAway.elapsed(staysAway.reached("RELEASED").getFirst()));
        }
    }

    /**
     * The server is down for the whole hour in which the owner may answer the final check-in: it goes out again at the
     * next check-in time with a full window, and the button of the old one works until then. The same in both designs,
     * because the check-ins and their timers are the same code.
     */
    @ParameterizedTest
    @EnumSource(names = {"BASELINE", "HYBRID"})
    void e8ADowntimeOverTheWholeFinalWindowRepeatsTheFinalCheckIn(Design design) {
        MutableSecurityClock clock = new MutableSecurityClock(START);
        try (RestartableServer server = new RestartableServer(clock, false)) {
            EvaluationServer running = server.start();
            running.begin();
            OwnerCase answers = new OwnerCase(running, design, INTERVAL);
            OwnerCase staysAway = new OwnerCase(running, design, INTERVAL);
            running.moveTo(answers.day(10));
            Instant back = answers.day(10).plus(ofHours(5));
            EvaluationServer restarted = restartAt(server, running, back, answers, staysAway);
            Instant again = answers.day(11);
            restarted.moveTo(again.minusSeconds(1));
            for (OwnerCase owner : List.of(answers, staysAway)) {
                assertThat(sent(restarted, owner)).containsExactly(owner.day(7), owner.day(9), owner.day(10));
                assertThat(owner.state()).isEqualTo("CHECK_IN_PENDING");
                owner.assertNobodyCanRead();
            }
            answers.answerBySms();
            assertThat(answers.state()).as("the button from before the downtime").isEqualTo("ACTIVE");
            Instant windowEnds = again.plus(OwnerCase.FINAL_WINDOW);
            restarted.moveTo(windowEnds.minusSeconds(1));
            assertThat(sent(restarted, staysAway)).hasSize(4).last().isEqualTo(again);
            assertThat(staysAway.state()).isEqualTo("CHECK_IN_PENDING");
            staysAway.assertNobodyCanRead();
            restarted.moveTo(windowEnds);
            String next = design == Design.BASELINE ? "RELEASED" : "AWAITING_CONFIRMATION";
            assertThat(staysAway.reached(next)).containsExactly(windowEnds);
            assertThat(answers.reached(next)).isEmpty();
            results.row("E8 down from the final check-in for 5 hours", design, "the old button still accepted at "
                    + answers.elapsed(again.minusSeconds(1)) + "; the final check-in again at "
                    + staysAway.elapsed(again) + "; the owner who stayed away: " + next + " at "
                    + staysAway.elapsed(staysAway.reached(next).getFirst()));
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

            restarted.moveTo(asked.plus(ofDays(10)).plus(ofMinutes(30)));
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
        // The job ran until the stop.
        server.passes(running.clock().now());
        server.stop();
        running.tickTo(time);
        EvaluationServer restarted = server.start();
        for (OwnerCase owner : owners) {
            owner.on(restarted);
        }
        restarted.sendDue();
        server.uptime().resume();
        restarted.dueEvents().processDue();
        restarted.settle();
        return restarted;
    }

    private static void assertPaused(OwnerCase owner) {
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("WAITING_PERIOD");
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
    }

    /** When the present step of the owner's process ends. */
    private static Instant dueAt(EvaluationServer server, OwnerCase owner) {
        return Objects.requireNonNull(server.store().find(owner.id).dueAt());
    }

    private static Instant waitingEnd(OwnerCase owner) {
        return OffsetDateTime.parse(owner.activation().path("waitingPeriodEndsAt").asString()).toInstant();
    }

    /**
     * One step after a restart: its time in the history against the start of the application or, when the outage moved the
     * step, against its new due time. Both are on one clock.
     */
    private static void record(String step, Design design, Instant started, Instant fired) {
        Duration delay = Duration.between(started, fired);
        assertThat(delay).as(step).isBetween(Duration.ZERO, ALLOWED_DELAY);
        results.row("E8 " + step, design, String.format(Locale.ROOT, "once, %.1f", delay.toMillis() / 1000.0)
                + " s after the start of the application began or, for the end of a window, after its new end");
    }

    /** The times of the check-ins that Telegram accepted, from the history. */
    private static List<Instant> sent(EvaluationServer server, OwnerCase owner) {
        return history(server, owner, "CHECK_IN_SENT", "TELEGRAM");
    }

    /** The times of the waiting-period notices that the mail server accepted, from the history. */
    // Of the waiting period only: the message about the first confirmation is a NOTICE_SENT before it.
    private static List<Instant> notices(EvaluationServer server, OwnerCase owner) {
        return accepted(server.store().history(owner.id, null, 10_000).reversed().stream()
                .dropWhile(event -> !"WAITING_PERIOD".equals(event.to())), "NOTICE_SENT", "EMAIL");
    }

    private static List<Instant> history(EvaluationServer server, OwnerCase owner, String type, String channel) {
        return accepted(server.store().history(owner.id, null, 10_000).reversed().stream(), type, channel);
    }

    private static List<Instant> accepted(Stream<ActivationStore.Audit> events, String type, String channel) {
        return events.filter(event -> type.equals(event.type()) && channel.equals(event.channel())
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
