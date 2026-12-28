package kz.dlp.activation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongSupplier;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The heartbeat of the activation job (section 13.4). {@link LateEvents} sees only the delay of an event; this class
 * sees the outage itself. The time during which the server did not run is given back to the windows in which somebody
 * could act: the final answer window, the window of a report and the waiting period.
 *
 * <p>An event that is already late is left to {@link LateEvents}, whose rules give the owner more: a new final check-in
 * or the full waiting period. Check-ins that are only scheduled do not move.
 */
@Component
class Uptime {

    /** A shorter gap, in real time, is a restart or a busy moment and changes nothing. */
    static final Duration ALLOWED_GAP = Duration.ofSeconds(60);

    private static final Logger LOG = LoggerFactory.getLogger(Uptime.class);

    private record Beat(Instant real, Instant business) {
    }

    private final JdbcClient jdbc;
    private final ActivationStore store;
    private final OwnerLock owners;
    private final TransactionTemplate transaction;
    private final BusinessClock business;
    private final SecurityClock security;
    private final LongSupplier nanos;
    /** The run at work; the job never runs twice at the same time. */
    private volatile @Nullable Run run;

    /** The start of a run on the clock and on the timer, which a pause of the computer does not move. */
    private record Run(Instant real, long nanos) {
    }

    @Autowired
    Uptime(JdbcClient jdbc, ActivationStore store, OwnerLock owners, TransactionTemplate transaction,
            BusinessClock business, SecurityClock security) {
        this(jdbc, store, owners, transaction, business, security, System::nanoTime);
    }

    Uptime(JdbcClient jdbc, ActivationStore store, OwnerLock owners, TransactionTemplate transaction,
            BusinessClock business, SecurityClock security, LongSupplier nanos) {
        this.nanos = nanos;
        this.jdbc = jdbc;
        this.store = store;
        this.owners = owners;
        this.transaction = transaction;
        this.business = business;
        this.security = security;
    }

    /**
     * Before the due events of a run: after an outage, extends the open windows by its length. The new times and the new
     * heartbeat are stored together, so a stop in between neither loses an outage nor counts it twice.
     */
    void resume() {
        transaction.executeWithoutResult(status -> {
            store.lockDueEvents();
            Beat now = new Beat(security.now(), business.now());
            run = new Run(now.real(), nanos.getAsLong());
            Beat last = jdbc.sql("select real_at, business_at from job_heartbeat").query(Uptime::stored).optional()
                    .orElse(null);
            if (last == null || Duration.between(last.real(), now.real()).compareTo(ALLOWED_GAP) <= 0) {
                return;
            }
            Duration outage = Duration.between(last.business(), now.business());
            // The clock of the demo starts again at the real time, so it can be behind the heartbeat.
            if (outage.isPositive()) {
                extend(outage);
            }
            save(now);
        });
    }

    /**
     * After the due events of a run: the server was running until now. A run may take long, but when the clock moved much
     * further than the timer, the computer stood still in between. Then the old heartbeat stays, and the next run sees
     * the outage.
     */
    void beat() {
        transaction.executeWithoutResult(status -> {
            store.lockDueEvents();
            Beat now = new Beat(security.now(), business.now());
            Run current = run;
            if (current != null && Duration.between(current.real(), now.real())
                    .minusNanos(nanos.getAsLong() - current.nanos()).compareTo(ALLOWED_GAP) > 0) {
                return;
            }
            save(now);
        });
    }

    private void save(Beat now) {
        jdbc.sql("""
                insert into job_heartbeat (real_at, business_at) values (?, ?)
                on conflict (id) do update set real_at = excluded.real_at, business_at = excluded.business_at""")
                .params(utc(now.real()), utc(now.business())).update();
    }

    private void extend(Duration outage) {
        List<UUID> open = jdbc.sql("select owner_id from activation_process where due_event in"
                        + " ('FINAL_EXPIRED', 'REPORT_EXPIRED', 'WAITING_NOTICE', 'WAITING_END')")
                .query(UUID.class).list();
        owners.lockAll(open);
        int extended = 0;
        for (UUID ownerId : open) {
            // Read under the lock: the owner may have answered or cancelled in the meantime.
            ActivationStore.Process process = store.find(ownerId);
            ActivationStore.Process longer = extended(process, outage);
            if (longer != process) {
                store.save(longer, security.now());
                extended++;
            }
        }
        LOG.warn("The activation job did not run for {} of business time; windows extended: {}", outage, extended);
    }

    private ActivationStore.Process extended(ActivationStore.Process process, Duration outage) {
        if (process.dueEvent() == null || LateEvents.late(process.dueAt(), business)) {
            return process;
        }
        Instant dueAt = Objects.requireNonNull(process.dueAt());
        return switch (process.dueEvent()) {
            case "FINAL_EXPIRED", "REPORT_EXPIRED" -> process.withDue(process.dueEvent(), dueAt.plus(outage));
            case "WAITING_NOTICE", "WAITING_END" -> waiting(process, dueAt, outage);
            default -> process;
        };
    }

    // While the countdown is paused, the next accepted notice starts the full waiting period anyway (FR-NOT-14).
    private ActivationStore.Process waiting(ActivationStore.Process process, Instant dueAt, Duration outage) {
        if (process.waitingPaused()) {
            return process;
        }
        Instant endsAt = Objects.requireNonNull(process.waitingEndsAt()).plus(outage);
        ActivationStore.Process longer = process.waiting(endsAt, false);
        if (outage.compareTo(LateEvents.tolerance(business)) > 0) {
            // The end that the owner was told has moved noticeably: tell the new one now.
            return longer.withDue("WAITING_NOTICE", business.now());
        }
        return "WAITING_END".equals(process.dueEvent()) ? longer.withDue("WAITING_END", endsAt)
                : longer.withDue("WAITING_NOTICE", dueAt);
    }

    private static Beat stored(ResultSet rs, int row) throws SQLException {
        return new Beat(rs.getObject("real_at", OffsetDateTime.class).toInstant(),
                rs.getObject("business_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
