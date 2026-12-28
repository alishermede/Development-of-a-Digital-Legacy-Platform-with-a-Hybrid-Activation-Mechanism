package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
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

/** The owner's clock in the database (contract v0.9.0): which times move, and only for one owner. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class OwnerClockStoreTests {

    /**
     * Timestamp columns that never move with the owner's clock: real-clock values (sessions, registrations,
     * invitations, uploads, codes, challenges, key events, channel links, rate limits, the time a row was saved) and
     * values shared by several owners (contacts, emulator subscriptions).
     */
    static final List<String> FIXED = List.of("owner.created_at", "owner_session.created_at",
            "owner_session.expires_at", "pending_registration.created_at", "pending_registration.expires_at",
            "contact.created_at", "contact.key_checked_at", "contact.key_check_notified_at",
            "contact.key_registered_at", "contact.key_check_asked_at", "contact.key_check_reminded_at",
            "contact.key_check_missed_at", "person.created_at",
            "person.invitation_expires_at", "invitation_send.sent_at", "capsule.created_at", "capsule.updated_at",
            "capsule_content.created_at", "capsule_content.expires_at", "share_set.created_at",
            "activation_settings.updated_at", "lost_key.lost_at", "key_change.changed_at",
            "sms_emulator_number.subscribed_at", "owner_telegram.linked_at", "owner_telegram_link.expires_at",
            "owner_phone.verified_at", "owner_phone_code.expires_at", "owner_channel_request.requested_at",
            "activation_process.updated_at", "share_report.reported_at",
            "share_request.requested_at", "share_notice.sent_at", "confirmation_notice.sent_at",
            "contact.key_check_failed_at", "person.accepted_at",
            "delivery.created_at", "delivery.first_attempt_at", "delivery.next_attempt_at", "delivery_attempt.due_at",
            "delivery_attempt.attempted_at",
            // Of the whole server, not of one owner.
            "job_heartbeat.real_at", "job_heartbeat.business_at");

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    OwnerClockStore store;

    @Test
    void everyTimestampColumnEitherMovesOrIsDeclaredFixed() {
        Set<String> columns = new TreeSet<>(jdbc.sql("""
                select table_name || '.' || column_name from information_schema.columns
                 where table_schema = 'public' and data_type = 'timestamp with time zone'""")
                .query(String.class).list());
        Set<String> classified = new TreeSet<>(OwnerClockStore.MOVED);
        classified.addAll(FIXED);

        assertThat(columns).as("a new timestamp column must be added to OwnerClockStore.MOVED or to FIXED")
                .isEqualTo(classified);
        assertThat(OwnerClockStore.MOVED).doesNotContainAnyElementsOf(FIXED);
    }

    @Test
    void aMoveShiftsTheBusinessTimesOfOneOwnerOnly() {
        UUID moved = TestOwners.create(jdbc, clock.now()).id();
        UUID other = TestOwners.create(jdbc, clock.now()).id();
        Instant due = clock.now().plus(Duration.ofDays(30));
        for (UUID owner : List.of(moved, other)) {
            jdbc.sql("""
                    insert into activation_process (owner_id, state, activation_id, last_answer_at, due_event, due_at,
                                                    updated_at)
                    values (?, 'ACTIVE', ?, ?, 'SEND_SCHEDULED', ?, ?)""")
                    .params(owner, UUID.randomUUID(), utc(clock.now()), utc(due), utc(clock.now())).update();
            jdbc.sql("insert into audit_event (owner_id, at, type) values (?, ?, 'STATE_CHANGED')")
                    .params(owner, utc(clock.now())).update();
        }

        store.move(moved, Duration.ofDays(3));
        store.move(moved, Duration.ofHours(5));

        assertThat(time("select due_at from activation_process where owner_id = ?", moved))
                .isEqualTo(due.minus(Duration.ofDays(3)).minus(Duration.ofHours(5)));
        assertThat(time("select last_answer_at from activation_process where owner_id = ?", moved))
                .isEqualTo(clock.now().minus(Duration.ofDays(3)).minus(Duration.ofHours(5)));
        assertThat(time("select at from audit_event where owner_id = ?", moved))
                .isEqualTo(clock.now().minus(Duration.ofDays(3)).minus(Duration.ofHours(5)));
        assertThat(time("select updated_at from activation_process where owner_id = ?", moved))
                .as("a real-clock value").isEqualTo(clock.now());
        assertThat(store.moved(moved)).isEqualTo(Duration.ofDays(3).plusHours(5));

        assertThat(time("select due_at from activation_process where owner_id = ?", other)).isEqualTo(due);
        assertThat(time("select at from audit_event where owner_id = ?", other)).isEqualTo(clock.now());
        assertThat(store.moved(other)).isZero();
    }

    private Instant time(String sql, UUID owner) {
        return jdbc.sql(sql).param(owner).query(OffsetDateTime.class).single().toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
