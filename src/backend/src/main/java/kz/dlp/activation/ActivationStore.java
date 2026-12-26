package kz.dlp.activation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.dlp.notifications.Channel;
import kz.dlp.shared.data.OwnerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The tables {@code activation_process} and {@code audit_event}. The owner's name, address and language for messages
 * are read from {@code owner} of the auth module, which depends on this module.
 */
@Repository
class ActivationStore {

    /** One owner's process; business times. An owner without a row is NOT_ARMED. */
    record Process(UUID ownerId, String state, @Nullable String stage, UUID activationId,
            @Nullable Instant lastAnswerAt, byte @Nullable [] tokenHash, boolean deliveryFault, boolean rekeyRequired,
            @Nullable String dueEvent, @Nullable Instant dueAt, @Nullable Instant waitingEndsAt,
            boolean waitingPaused, @Nullable UUID messageId, byte @Nullable [] pendingTokenHash,
            @Nullable String startedBy) {

        static Process notArmed(UUID ownerId) {
            return new Process(ownerId, "NOT_ARMED", null, UUID.randomUUID(), null, null, false, false, null, null,
                    null, false, null, null, null);
        }

        Process waiting(@Nullable Instant endsAt, boolean paused) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, tokenHash, deliveryFault,
                    rekeyRequired, dueEvent, dueAt, endsAt, paused, messageId, pendingTokenHash, startedBy);
        }

        Process withRekey(boolean required) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, tokenHash, deliveryFault, required,
                    dueEvent, dueAt, waitingEndsAt, waitingPaused, messageId, pendingTokenHash, startedBy);
        }

        Process withState(String newState, @Nullable String newStage) {
            return new Process(ownerId, newState, newStage, activationId, lastAnswerAt, tokenHash, deliveryFault,
                    rekeyRequired, dueEvent, dueAt, waitingEndsAt, waitingPaused, messageId, pendingTokenHash, startedBy);
        }

        Process withDue(@Nullable String event, @Nullable Instant at) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, tokenHash, deliveryFault,
                    rekeyRequired, event, at, waitingEndsAt, waitingPaused, messageId, pendingTokenHash, startedBy);
        }

        Process withToken(byte @Nullable [] hash) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, hash, deliveryFault, rekeyRequired,
                    dueEvent, dueAt, waitingEndsAt, waitingPaused, messageId, pendingTokenHash, startedBy);
        }

        Process withFault(boolean fault) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, tokenHash, fault, rekeyRequired,
                    dueEvent, dueAt, waitingEndsAt, waitingPaused, messageId, pendingTokenHash, startedBy);
        }

        /**
         * The current check-in or waiting notice; its result counts, that of an earlier one does not. {@code pending}
         * is the token of a check-in that no channel took yet.
         */
        Process withMessage(@Nullable UUID id, byte @Nullable [] pending) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, tokenHash, deliveryFault,
                    rekeyRequired, dueEvent, dueAt, waitingEndsAt, waitingPaused, id, pending, startedBy);
        }

        /** What asked the trusted persons: {@link #SILENCE}, {@link #REPORT}, or null when nothing did. */
        Process withStart(@Nullable String cause) {
            return new Process(ownerId, state, stage, activationId, lastAnswerAt, tokenHash, deliveryFault,
                    rekeyRequired, dueEvent, dueAt, waitingEndsAt, waitingPaused, messageId, pendingTokenHash, cause);
        }

        /** Whether a trusted person started the confirmations of this activation (FR-ACT-17). */
        boolean reported() {
            return REPORT.equals(startedBy);
        }

        Process answered(Instant at) {
            return new Process(ownerId, "ACTIVE", null, activationId, at, null, false, rekeyRequired, dueEvent,
                    dueAt, null, false, null, null, null);
        }

        Process cancelled(Instant at) {
            return new Process(ownerId, "ACTIVE", null, UUID.randomUUID(), at, null, false, true, dueEvent, dueAt,
                    null, false, null, null, null);
        }
    }

    /** {@code startedBy}: the owner left the check-ins unanswered (FR-ACT-07). */
    static final String SILENCE = "SILENCE";
    /** {@code startedBy}: a trusted person reported the event (FR-ACT-17). */
    static final String REPORT = "REPORT";

    /** A trusted person whom no channel reached is asked again ({@link Confirmations#askAgain}). */
    static final String ASK_AGAIN = "ASK_AGAIN";

    /**
     * An event whose business time has come. {@code subjectId}: the capsule of CAPSULE_AVAILABLE, the trusted person of
     * {@link #ASK_AGAIN}, otherwise null.
     */
    record Due(UUID ownerId, String event, Instant dueAt, @Nullable UUID subjectId) {
    }

    /** One line of the history. */
    record Audit(Instant at, String type, @Nullable String from, @Nullable String to, @Nullable String channel,
            @Nullable String result, @Nullable Integer attempt, @Nullable UUID personId,
            @Nullable UUID capsuleId) {
    }

    /** What a message to the owner needs. */
    record Owner(@Nullable String name, String email, String language) {
    }

    private static final String COLUMNS = """
            owner_id, state, stage, activation_id, last_answer_at, check_in_token_hash, delivery_fault,
            rekey_required, due_event, due_at, waiting_ends_at, waiting_paused, message_id, pending_token_hash,
            started_by""";

    private final JdbcClient jdbc;
    private final OwnerLock ownerLock;

    ActivationStore(JdbcClient jdbc, OwnerLock ownerLock) {
        this.jdbc = jdbc;
        this.ownerLock = ownerLock;
    }

    Process find(UUID ownerId) {
        return stored(ownerId).orElseGet(() -> Process.notArmed(ownerId));
    }

    private Optional<Process> stored(UUID ownerId) {
        return jdbc.sql("select " + COLUMNS + " from activation_process where owner_id = ?").param(ownerId)
                .query(ActivationStore::process).optional();
    }

    /**
     * Like {@link #find}, but an owner without a row gets a NOT_ARMED row, so every read returns the same
     * {@code activationId} until a cancellation (contract, ActivationState). A stored row is only read: the plain
     * select never waits for other transactions. Only the first read writes, and it takes the owner lock first, in
     * the same order as every other writer of the row; an insert without the lock deadlocks with a concurrent first
     * arm (its foreign-key check waits for the owner row that arm holds, while arm waits for the inserted row).
     * Needs a transaction; 401 if the account was deleted in the meantime.
     */
    Process findOrCreate(UUID ownerId, Instant realNow) {
        Optional<Process> existing = stored(ownerId);
        if (existing.isPresent()) {
            return existing.get();
        }
        ownerLock.lock(ownerId);
        jdbc.sql("""
                insert into activation_process (owner_id, state, activation_id, updated_at)
                values (?, 'NOT_ARMED', ?, ?) on conflict (owner_id) do nothing""")
                .params(ownerId, UUID.randomUUID(), utc(realNow)).update();
        return find(ownerId);
    }

    /** The process whose current check-in, or whose check-in without a confirmed transport, has this token. */
    Optional<Process> findByToken(byte[] tokenHash) {
        return jdbc.sql("select " + COLUMNS + " from activation_process"
                        + " where check_in_token_hash = ? or pending_token_hash = ?")
                .params(tokenHash, tokenHash).query(ActivationStore::process).optional();
    }

    void save(Process process, Instant realNow) {
        jdbc.sql("insert into activation_process (" + COLUMNS + ", updated_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + """
                        on conflict (owner_id) do update set state = excluded.state, stage = excluded.stage,
                            activation_id = excluded.activation_id, last_answer_at = excluded.last_answer_at,
                            check_in_token_hash = excluded.check_in_token_hash,
                            delivery_fault = excluded.delivery_fault, rekey_required = excluded.rekey_required,
                            due_event = excluded.due_event, due_at = excluded.due_at,
                            waiting_ends_at = excluded.waiting_ends_at, waiting_paused = excluded.waiting_paused,
                            message_id = excluded.message_id,
                            pending_token_hash = excluded.pending_token_hash,
                            started_by = excluded.started_by,
                            fault_warned_at = case when excluded.delivery_fault then activation_process.fault_warned_at end,
                            updated_at = excluded.updated_at""")
                .params(process.ownerId(), process.state(), process.stage(), process.activationId(),
                        utc(process.lastAnswerAt()), process.tokenHash(), process.deliveryFault(),
                        process.rekeyRequired(), process.dueEvent(), utc(process.dueAt()),
                        utc(process.waitingEndsAt()), process.waitingPaused(), process.messageId(),
                        process.pendingTokenHash(), process.startedBy(), utc(realNow))
                .update();
    }

    /**
     * Takes the right to warn the owner of a delivery fault: true for the first warning of the fault, and again when the
     * last one is at least this old. The end of the fault forgets it ({@link #save}).
     */
    boolean takeFaultWarning(UUID ownerId, Instant now, Duration pause) {
        return jdbc.sql("update activation_process set fault_warned_at = ? where owner_id = ? and delivery_fault"
                        + " and (fault_warned_at is null or fault_warned_at <= ?)")
                .params(utc(now), ownerId, utc(now.minus(pause))).update() == 1;
    }

    /** The warning reached nobody: the next failed check-in may warn again. */
    void forgetFaultWarning(UUID ownerId) {
        jdbc.sql("update activation_process set fault_warned_at = null where owner_id = ?").param(ownerId).update();
    }

    /**
     * The first due event in the order of the contract: due time, then owner ID, then event type. Events of the
     * owners in {@code without} are left out.
     */
    Optional<Due> nextDue(Instant businessNow, Set<UUID> without) {
        return jdbc.sql("""
                select owner_id, event, due_at, subject_id from (
                    select owner_id, due_event as event, due_at, cast(null as uuid) as subject_id
                      from activation_process where due_at <= ?
                    union all
                    select owner_id, 'CAPSULE_AVAILABLE', coalesce(next_notice_at, available_at), capsule_id
                      from released_capsule where not notified and coalesce(next_notice_at, available_at) <= ?
                    union all
                    select owner_id, 'ASK_AGAIN', again_at, person_id
                      from confirmation_request where again_at <= ?) due
                 where owner_id <> all(cast(? as uuid[]))
                 order by due_at, owner_id, event, subject_id limit 1""")
                .params(utc(businessNow), utc(businessNow), utc(businessNow),
                        without.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}")))
                .query((rs, row) -> new Due(rs.getObject("owner_id", UUID.class), rs.getString("event"),
                        rs.getObject("due_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("subject_id", UUID.class)))
                .optional();
    }

    /** The first due time after this one, of any owner. */
    Optional<Instant> nextDueTimeAfter(Instant time) {
        return jdbc.sql("""
                select due_at from (
                    select due_at from activation_process where due_at > ?
                    union all
                    select coalesce(next_notice_at, available_at)
                      from released_capsule where not notified and coalesce(next_notice_at, available_at) > ?
                    union all
                    select again_at from confirmation_request where again_at > ?) due
                 order by due_at limit 1""")
                .params(utc(time), utc(time), utc(time)).query(OffsetDateTime.class).optional().map(OffsetDateTime::toInstant);
    }

    /**
     * The next event of one owner, due or not, in the same order as {@link #nextDue} (the owner's clock). Without
     * {@link #ASK_AGAIN}: it repeats a message and is not a step of the process.
     */
    Optional<Due> nextDueOf(UUID ownerId) {
        return jdbc.sql("""
                select owner_id, event, due_at, subject_id from (
                    select owner_id, due_event as event, due_at, cast(null as uuid) as subject_id
                      from activation_process where owner_id = ? and due_at is not null
                    union all
                    select owner_id, 'CAPSULE_AVAILABLE', coalesce(next_notice_at, available_at), capsule_id
                      from released_capsule where owner_id = ? and not notified) due
                 order by due_at, event, subject_id limit 1""")
                .params(ownerId, ownerId)
                .query((rs, row) -> new Due(rs.getObject("owner_id", UUID.class), rs.getString("event"),
                        rs.getObject("due_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("subject_id", UUID.class)))
                .optional();
    }

    /** Waits until no other caller processes due events; held until the transaction ends (ADR 0005, point 5). */
    void lockDueEvents() {
        jdbc.sql("select pg_advisory_xact_lock(?)").param(DUE_EVENTS_LOCK).query((rs, row) -> 1).single();
    }

    // "DL_DUE" with a version; any constant that no other code uses.
    private static final long DUE_EVENTS_LOCK = 0x444c5f4455450001L;

    void audit(UUID ownerId, Instant at, String type, @Nullable String from, @Nullable String to,
            @Nullable String channel, @Nullable String result) {
        jdbc.sql("""
                insert into audit_event (owner_id, at, type, from_state, to_state, channel, result)
                values (?, ?, ?, ?, ?, ?, ?)""")
                .params(ownerId, utc(at), type, from, to, channel, result).update();
    }

    /** A history line about a channel, a person or a capsule, without a transition. */
    void auditAbout(UUID ownerId, Instant at, String type, @Nullable String channel, @Nullable String result,
            @Nullable UUID personId, @Nullable UUID capsuleId) {
        jdbc.sql("""
                insert into audit_event (owner_id, at, type, channel, result, person_id, capsule_id)
                values (?, ?, ?, ?, ?, ?, ?)""")
                .params(ownerId, utc(at), type, channel, result, personId, capsuleId).update();
    }

    /** One attempt to send a check-in or a notice (FR-NOT-12). */
    void auditAttempt(UUID ownerId, Instant at, String type, Channel channel, int attempt, boolean accepted,
            @Nullable UUID personId, @Nullable UUID capsuleId) {
        jdbc.sql("""
                insert into audit_event (owner_id, at, type, channel, result, attempt, person_id, capsule_id)
                values (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(ownerId, utc(at), type, channel.name(), accepted ? "ACCEPTED" : "FAILED", attempt, personId,
                        capsuleId).update();
    }

    List<Audit> history(UUID ownerId, @Nullable Instant before, int limit) {
        return jdbc.sql("""
                select at, type, from_state, to_state, channel, result, attempt, person_id, capsule_id from audit_event
                 where owner_id = ? and (cast(? as timestamptz) is null or at < ?)
                 order by at desc, id desc limit ?""")
                .params(ownerId, utc(before), utc(before), limit)
                .query((rs, row) -> new Audit(rs.getObject("at", OffsetDateTime.class).toInstant(),
                        rs.getString("type"), rs.getString("from_state"), rs.getString("to_state"),
                        rs.getString("channel"), rs.getString("result"), rs.getObject("attempt", Integer.class),
                        rs.getObject("person_id", UUID.class),
                        rs.getObject("capsule_id", UUID.class)))
                .list();
    }

    Owner owner(UUID ownerId) {
        return jdbc.sql("select name, email, language from owner where id = ?").param(ownerId)
                .query((rs, row) -> new Owner(rs.getString("name"), rs.getString("email"), rs.getString("language")))
                .single();
    }

    private static Process process(ResultSet rs, int row) throws SQLException {
        return new Process(rs.getObject("owner_id", UUID.class), rs.getString("state"), rs.getString("stage"),
                rs.getObject("activation_id", UUID.class), instant(rs, "last_answer_at"),
                rs.getBytes("check_in_token_hash"), rs.getBoolean("delivery_fault"), rs.getBoolean("rekey_required"),
                rs.getString("due_event"), instant(rs, "due_at"), instant(rs, "waiting_ends_at"),
                rs.getBoolean("waiting_paused"), rs.getObject("message_id", UUID.class),
                rs.getBytes("pending_token_hash"), rs.getString("started_by"));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
