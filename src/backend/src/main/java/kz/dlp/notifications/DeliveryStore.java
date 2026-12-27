package kz.dlp.notifications;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables {@code delivery} and {@code delivery_attempt}. All times are real-clock times. */
@Repository
class DeliveryStore {

    private static final String COLUMNS = """
            id, message_id, kind, owner_id, person_id, contact_id, activation_id, version, subject_id, one_is_enough,
            channel, status, attempts, created_at, first_attempt_at, next_attempt_at, sending, payload""";

    // The rows are locked in the order of their IDs, so two callers never wait for each other in a circle.
    private static final String DROP = """
            update delivery set status = 'DROPPED', next_attempt_at = null, sending = false, payload = null
             where id in (select id from delivery where status = 'PENDING' and %s order by id for update)""";

    private final JdbcClient jdbc;

    DeliveryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Delivery delivery) {
        Message message = delivery.message();
        jdbc.sql("insert into delivery (" + COLUMNS + ") values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(delivery.id(), message.id(), message.kind(), message.ownerId(), message.personId(),
                        message.contactId(), message.activationId(), message.version(), message.subjectId(),
                        message.oneIsEnough(), delivery.channel().name(), delivery.status().name(),
                        delivery.attempts(), utc(delivery.createdAt()), utc(delivery.firstAttemptAt()),
                        utc(delivery.nextAttemptAt()), delivery.sending(), delivery.payload())
                .update();
    }

    void update(Delivery delivery) {
        jdbc.sql("""
                update delivery set status = ?, attempts = ?, first_attempt_at = ?, next_attempt_at = ?, sending = ?,
                                    payload = ? where id = ?""")
                .params(delivery.status().name(), delivery.attempts(), utc(delivery.firstAttemptAt()),
                        utc(delivery.nextAttemptAt()), delivery.sending(), delivery.payload(), delivery.id())
                .update();
    }

    Optional<Delivery> lock(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from delivery where id = ? for update").param(id)
                .query(DeliveryStore::delivery).optional();
    }

    /** One claim at a time for all channels of a message, until the transaction ends. */
    void lockMessage(UUID deliveryId) {
        jdbc.sql("""
                select pg_advisory_xact_lock(hashtextextended(message_id::text, 0)) from delivery where id = ?""")
                .param(deliveryId).query((rs, row) -> 1).list();
    }

    /** In the order of {@link Channel}. */
    List<Delivery> ofMessage(UUID messageId) {
        return jdbc.sql("select " + COLUMNS + " from delivery where message_id = ?").param(messageId)
                .query(DeliveryStore::delivery).list().stream()
                .sorted((a, b) -> a.channel().compareTo(b.channel())).toList();
    }

    List<UUID> due(Channel channel, Instant now, int limit) {
        return jdbc.sql("""
                select id from delivery where status = 'PENDING' and channel = ? and next_attempt_at <= ?
                 order by next_attempt_at, id limit ?""")
                .params(channel.name(), utc(now), limit).query(UUID.class).list();
    }

    /** Older messages of this kind to the same receiver about the same subject say something that is not true now. */
    void dropOlder(Message message) {
        jdbc.sql(DROP.formatted("""
                kind = ? and message_id <> ? and owner_id is not distinct from ?
                   and person_id is not distinct from ? and contact_id is not distinct from ?
                   and subject_id is not distinct from ?"""))
                .params(message.kind(), message.id(), message.ownerId(), message.personId(), message.contactId(),
                        message.subjectId())
                .update();
    }

    void dropOtherChannels(Delivery taken) {
        jdbc.sql(DROP.formatted("message_id = ? and id <> ?")).params(taken.message().id(), taken.id()).update();
    }

    void drop(UUID ownerId, @Nullable UUID personId, Collection<String> kinds) {
        jdbc.sql(DROP.formatted("owner_id = :owner and kind in (:kinds)"
                        + " and (:person::uuid is null or person_id = :person::uuid)"))
                .param("owner", ownerId).param("person", personId).param("kinds", kinds).update();
    }

    void attempt(UUID deliveryId, int attempt, Instant dueAt, Instant at, String status,
            @Nullable DeliveryResult result) {
        jdbc.sql("""
                insert into delivery_attempt (delivery_id, attempt, due_at, attempted_at, status, category,
                                              provider_message_id) values (?, ?, ?, ?, ?, ?, ?)""")
                .params(deliveryId, attempt, utc(dueAt), utc(at), status, category(result),
                        result == null ? null : result.providerMessageId())
                .update();
    }

    void finishAttempt(UUID deliveryId, int attempt, DeliveryResult result) {
        jdbc.sql("""
                update delivery_attempt set status = ?, category = ?, provider_message_id = ?
                 where delivery_id = ? and attempt = ?""")
                .params(result.outcome().name(), category(result), result.providerMessageId(), deliveryId, attempt)
                .update();
    }

    /** The server stopped during this attempt, or its result could not be stored. */
    void interrupted(UUID deliveryId, int attempt) {
        jdbc.sql("""
                update delivery_attempt set status = 'UNKNOWN'
                 where delivery_id = ? and attempt = ? and status = 'STARTED'""")
                .params(deliveryId, attempt).update();
    }

    boolean ownerExists(UUID ownerId) {
        return jdbc.sql("select exists (select 1 from owner where id = ?)").param(ownerId).query(Boolean.class)
                .single();
    }

    /** The status of the newest message of this kind to each person of the owner. */
    Map<UUID, Delivery.Status> newest(String kind, UUID ownerId) {
        Map<UUID, Delivery.Status> statuses = new HashMap<>();
        jdbc.sql("""
                select distinct on (person_id) person_id, status from delivery
                 where owner_id = ? and kind = ? and person_id is not null
                 order by person_id, created_at desc, id""")
                .params(ownerId, kind)
                .query(rs -> {
                    statuses.put(rs.getObject("person_id", UUID.class),
                            Delivery.Status.valueOf(rs.getString("status")));
                });
        return statuses;
    }

    private static @Nullable String category(@Nullable DeliveryResult result) {
        return result == null || result.category() == null ? null : result.category().name();
    }

    private static Delivery delivery(ResultSet rs, int row) throws SQLException {
        Message message = new Message(rs.getObject("message_id", UUID.class), rs.getString("kind"),
                rs.getObject("owner_id", UUID.class), rs.getObject("person_id", UUID.class),
                rs.getObject("contact_id", UUID.class), rs.getObject("activation_id", UUID.class),
                rs.getString("version"), rs.getObject("subject_id", UUID.class), rs.getBoolean("one_is_enough"));
        return new Delivery(rs.getObject("id", UUID.class), message, Channel.valueOf(rs.getString("channel")),
                Delivery.Status.valueOf(rs.getString("status")), rs.getInt("attempts"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), instant(rs, "first_attempt_at"),
                instant(rs, "next_attempt_at"), rs.getBoolean("sending"), rs.getBytes("payload"));
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static @Nullable OffsetDateTime utc(@Nullable Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
