package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;
import kz.dlp.auth.AuthKeyHasher;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.notifications.Channel;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * A running test server for the evaluation scenarios, and its clock, which moves from event to event: the due events of
 * the processes and the retries of the messages (FR-NOT-12).
 */
record EvaluationServer(int port, JdbcClient jdbc, MutableSecurityClock clock, ActivationStore store,
        ActivationEngine engine, DueEvents dueEvents, CapsuleCatalog capsules, AuthKeyHasher hasher,
        RecordedChannels channels, MessageQueue messages, Outbox outbox) {

    static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    static final LocalTime CHECK_IN_TIME = LocalTime.of(10, 0);

    static EvaluationServer of(ApplicationContext context) {
        return new EvaluationServer(((WebServerApplicationContext) context).getWebServer().getPort(),
                context.getBean(JdbcClient.class), context.getBean(MutableSecurityClock.class),
                context.getBean(ActivationStore.class), context.getBean(ActivationEngine.class),
                context.getBean(DueEvents.class), context.getBean(CapsuleCatalog.class),
                context.getBean(AuthKeyHasher.class), context.getBean(RecordedChannels.class),
                context.getBean(MessageQueue.class), context.getBean(Outbox.class));
    }

    /**
     * Before a scenario: no event and no message of an earlier test is left, and it is 10:00 in Almaty, the time of the check-ins.
     * An owner armed now gets every check-in after whole days.
     */
    void begin() {
        settle();
        jdbc.sql("delete from confirmation_request").update();
        jdbc.sql("delete from delivery").update();
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("update released_capsule set notified = true").update();
        ZonedDateTime today = clock.now().atZone(ALMATY).with(CHECK_IN_TIME);
        tickTo((today.toInstant().isBefore(clock.now()) ? today.plusDays(1) : today).toInstant());
    }

    /** Moves the clock to each due event in turn, processes it at its own time, and stops at {@code target}. */
    void moveTo(Instant target) {
        settle();
        for (Instant next = next(target); next != null; next = next(target)) {
            tickTo(next);
            sendDue();
            if (store.nextDue(clock.now(), Set.of()).isPresent()) {
                assertThat(dueEvents.processDue()).as("events processed at " + clock.now()).isPositive();
                settle();
            }
        }
        tickTo(target);
    }

    /** The next due event or retry up to this time. */
    private @Nullable Instant next(Instant target) {
        Optional<Instant> event = store.nextDue(target, Set.of()).map(ActivationStore.Due::dueAt);
        Optional<Instant> retry = jdbc.sql("""
                select next_attempt_at from delivery where status = 'PENDING' and next_attempt_at <= ?
                 order by next_attempt_at limit 1""").param(OffsetDateTime.ofInstant(target, ZoneOffset.UTC))
                .query(OffsetDateTime.class).optional().map(OffsetDateTime::toInstant);
        if (event.isEmpty() || retry.isEmpty()) {
            return event.or(() -> retry).orElse(null);
        }
        return event.get().isBefore(retry.get()) ? event.get() : retry.get();
    }

    /** What the jobs of the outbox do: every attempt that is due now, on each channel. */
    void sendDue() {
        for (int run = 0; run < 100 && isDue(); run++) {
            for (Channel channel : Channel.values()) {
                outbox.sendDue(channel);
            }
        }
        assertThat(isDue()).as("a message is still to be sent at " + clock.now()).isFalse();
    }

    private boolean isDue() {
        return jdbc.sql("select exists (select 1 from delivery where status = 'PENDING' and next_attempt_at <= ?)")
                .param(OffsetDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).query(Boolean.class).single();
    }

    /** Waits for the messages that go after the commit, so that they keep their time and order. */
    void settle() {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (messages.pending() > 0) {
            assertThat(System.nanoTime()).as("the queue is empty in time").isLessThan(end);
            Thread.onSpinWait();
        }
    }

    void tickTo(Instant time) {
        if (time.isAfter(clock.now())) {
            clock.tick(Duration.between(clock.now(), time));
        }
    }
}
