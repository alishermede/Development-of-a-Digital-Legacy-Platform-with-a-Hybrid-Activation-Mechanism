package kz.dlp.activation;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Moves one owner's process forward in business time by shifting its stored business times back (the owner's clock,
 * contract v0.9.0, demo profile only). Real-clock values never move, and nothing of another owner is touched.
 */
@Repository
class OwnerClockStore {

    /**
     * Every business-time column of one owner's process. A new timestamp column must be added here or to the list of
     * columns that never move in {@code OwnerClockTests}; that test fails until it is.
     */
    static final List<String> MOVED = List.of("activation_process.last_answer_at", "activation_process.due_at",
            "activation_process.waiting_ends_at", "activation_process.fault_warned_at",
            "audit_event.at", "confirmation.received_at", "confirmation_request.again_at",
            "released_capsule.available_at", "released_capsule.next_notice_at", "released_recipient.notified_at");

    private final JdbcClient jdbc;

    OwnerClockStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Shifts the process back by {@code by}; the caller holds the owner lock. */
    void move(UUID ownerId, Duration by) {
        long micros = by.truncatedTo(ChronoUnit.MICROS).toNanos() / 1_000;
        if (micros <= 0) {
            return;
        }
        String back = " - ? * interval '1 microsecond'";
        jdbc.sql("update activation_process set last_answer_at = last_answer_at" + back + ", due_at = due_at" + back
                + ", waiting_ends_at = waiting_ends_at" + back + ", fault_warned_at = fault_warned_at" + back
                + " where owner_id = ?")
                .params(micros, micros, micros, micros, ownerId).update();
        jdbc.sql("update audit_event set at = at" + back + " where owner_id = ?").params(micros, ownerId).update();
        jdbc.sql("update confirmation set received_at = received_at" + back + " where owner_id = ?")
                .params(micros, ownerId).update();
        jdbc.sql("update confirmation_request set again_at = again_at" + back + " where owner_id = ?")
                .params(micros, ownerId).update();
        jdbc.sql("update released_capsule set available_at = available_at" + back + ", next_notice_at = next_notice_at"
                + back + " where owner_id = ?").params(micros, micros, ownerId).update();
        jdbc.sql("update released_recipient set notified_at = notified_at" + back + " where capsule_id in "
                + "(select capsule_id from released_capsule where owner_id = ?)").params(micros, ownerId).update();
        jdbc.sql("""
                insert into owner_clock (owner_id, moved_micros) values (?, ?)
                    on conflict (owner_id) do update set moved_micros = owner_clock.moved_micros + excluded.moved_micros""")
                .params(ownerId, micros).update();
    }

    /** How far the process was moved in total. */
    Duration moved(UUID ownerId) {
        return jdbc.sql("select moved_micros from owner_clock where owner_id = ?").param(ownerId)
                .query(Long.class).optional().map(micros -> Duration.of(micros, ChronoUnit.MICROS))
                .orElse(Duration.ZERO);
    }
}
