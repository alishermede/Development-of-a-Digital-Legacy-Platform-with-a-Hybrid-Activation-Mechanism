package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;
import kz.dlp.auth.AuthKeyHasher;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.notifications.MessageQueue;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** A running test server for the evaluation scenarios, and its clock, which moves from event to event. */
record EvaluationServer(int port, JdbcClient jdbc, MutableSecurityClock clock, ActivationStore store,
        ActivationEngine engine, DueEvents dueEvents, CapsuleCatalog capsules, AuthKeyHasher hasher,
        RecordedChannels channels, MessageQueue messages) {

    static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    static final LocalTime CHECK_IN_TIME = LocalTime.of(10, 0);

    static EvaluationServer of(ApplicationContext context) {
        return new EvaluationServer(((WebServerApplicationContext) context).getWebServer().getPort(),
                context.getBean(JdbcClient.class), context.getBean(MutableSecurityClock.class),
                context.getBean(ActivationStore.class), context.getBean(ActivationEngine.class),
                context.getBean(DueEvents.class), context.getBean(CapsuleCatalog.class),
                context.getBean(AuthKeyHasher.class), context.getBean(RecordedChannels.class),
                context.getBean(MessageQueue.class));
    }

    /**
     * Before a scenario: no event of an earlier test is left, and it is 10:00 in Almaty, the time of the check-ins.
     * An owner armed now gets every check-in after whole days.
     */
    void begin() {
        jdbc.sql("update activation_process set due_event = null, due_at = null").update();
        jdbc.sql("update released_capsule set notified = true").update();
        ZonedDateTime today = clock.now().atZone(ALMATY).with(CHECK_IN_TIME);
        tickTo((today.toInstant().isBefore(clock.now()) ? today.plusDays(1) : today).toInstant());
    }

    /** Moves the clock to each due event in turn, processes it at its own time, and stops at {@code target}. */
    void moveTo(Instant target) {
        for (Optional<ActivationStore.Due> next = store.nextDue(target, Set.of()); next.isPresent();
                next = store.nextDue(target, Set.of())) {
            tickTo(next.get().dueAt());
            assertThat(dueEvents.processDue()).as("events processed at " + clock.now()).isPositive();
        }
        tickTo(target);
    }

    void tickTo(Instant time) {
        if (time.isAfter(clock.now())) {
            clock.tick(Duration.between(clock.now(), time));
        }
    }
}
