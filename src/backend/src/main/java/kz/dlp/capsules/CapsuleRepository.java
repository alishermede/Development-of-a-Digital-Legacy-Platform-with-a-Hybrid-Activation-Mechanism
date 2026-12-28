package kz.dlp.capsules;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables {@code capsule} and {@code capsule_recipient}, with the state of the capsule's content. */
@Repository
class CapsuleRepository {

    /** A capsule as the owner sees it; {@code sizeBytes} is null until content is committed. */
    record CapsuleRow(UUID id, byte[] encryptedTitle, byte[] ownerWrappedKey, int keyVersion, int releaseDelayDays,
            Instant updatedAt, @Nullable Integer sizeBytes, boolean uploadPending, List<UUID> recipientIds) {
    }

    private final JdbcClient jdbc;

    CapsuleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The owner's capsules, oldest first; a pending upload counts only until it expires. */
    List<CapsuleRow> findByOwner(UUID ownerId, Instant now) {
        return query("c.owner_id = ?", now, ownerId);
    }

    Optional<CapsuleRow> find(UUID ownerId, UUID capsuleId, Instant now) {
        return query("c.owner_id = ? and c.id = ?", now, ownerId, capsuleId).stream().findFirst();
    }

    /** A capsule with its owner. */
    record OwnedRow(UUID ownerId, CapsuleRow capsule) {
    }

    /** A capsule by ID alone, for its recipients after the release. */
    Optional<OwnedRow> findById(UUID capsuleId) {
        UUID ownerId = jdbc.sql("select owner_id from capsule where id = ?").param(capsuleId).query(UUID.class)
                .optional().orElse(null);
        if (ownerId == null) {
            return Optional.empty();
        }
        return query("c.owner_id = ? and c.id = ?", Instant.EPOCH, ownerId, capsuleId).stream().findFirst()
                .map(row -> new OwnedRow(ownerId, row));
    }

    boolean exists(UUID capsuleId) {
        return jdbc.sql("select exists (select 1 from capsule where id = ?)").param(capsuleId)
                .query(Boolean.class).single();
    }

    int count(UUID ownerId) {
        return jdbc.sql("select count(*) from capsule where owner_id = ?").param(ownerId).query(Integer.class).single();
    }

    void insert(UUID id, UUID ownerId, byte[] encryptedTitle, byte[] ownerWrappedKey, int releaseDelayDays,
            Instant now) {
        jdbc.sql("""
                insert into capsule (id, owner_id, encrypted_title, owner_wrapped_key, key_version,
                                     release_delay_days, created_at, updated_at)
                values (?, ?, ?, ?, 0, ?, ?, ?)""")
                .params(id, ownerId, encryptedTitle, ownerWrappedKey, releaseDelayDays, utc(now), utc(now)).update();
    }

    void replaceRecipients(UUID capsuleId, Set<UUID> recipientIds) {
        jdbc.sql("delete from capsule_recipient where capsule_id = ?").param(capsuleId).update();
        for (UUID personId : recipientIds) {
            jdbc.sql("insert into capsule_recipient (capsule_id, person_id) values (?, ?)")
                    .params(capsuleId, personId).update();
        }
    }

    void update(UUID capsuleId, byte[] encryptedTitle, int releaseDelayDays, Instant now) {
        jdbc.sql("update capsule set encrypted_title = ?, release_delay_days = ?, updated_at = ? where id = ?")
                .params(encryptedTitle, releaseDelayDays, utc(now), capsuleId).update();
    }

    /** The values that a commit of shares switches together with the content. */
    void commit(UUID capsuleId, int keyVersion, byte[] encryptedTitle, byte[] ownerWrappedKey, Instant now) {
        jdbc.sql("""
                update capsule set key_version = ?, encrypted_title = ?, owner_wrapped_key = ?, updated_at = ?
                 where id = ?""")
                .params(keyVersion, encryptedTitle, ownerWrappedKey, utc(now), capsuleId).update();
    }

    /** Deletes the capsule, its content, recipients and shares in one statement (FR-OWN-05). */
    boolean delete(UUID ownerId, UUID capsuleId) {
        return jdbc.sql("delete from capsule where owner_id = ? and id = ?").params(ownerId, capsuleId).update() == 1;
    }

    private List<CapsuleRow> query(String where, Instant now, Object... params) {
        List<Object> all = new ArrayList<>();
        all.add(utc(now));
        all.addAll(List.of(params));
        List<CapsuleRow> capsules = jdbc.sql("""
                select c.id, c.encrypted_title, c.owner_wrapped_key, c.key_version, c.release_delay_days,
                       c.updated_at,
                       (select size_bytes from capsule_content where capsule_id = c.id and committed) as size_bytes,
                       exists (select 1 from capsule_content
                                where capsule_id = c.id and not committed and expires_at > ?) as upload_pending
                  from capsule c
                """ + " where " + where + " order by c.created_at, c.id")
                .params(all).query(CapsuleRepository::row).list();
        if (capsules.isEmpty()) {
            return capsules;
        }
        Map<UUID, List<UUID>> recipients = new HashMap<>();
        jdbc.sql("""
                select capsule_id, person_id from capsule_recipient where capsule_id = any(?)
                 order by capsule_id, person_id""")
                .param(capsules.stream().map(CapsuleRow::id).toArray(UUID[]::new))
                .query((ResultSet rs) -> {
                    recipients.computeIfAbsent(rs.getObject(1, UUID.class), id -> new ArrayList<>())
                            .add(rs.getObject(2, UUID.class));
                });
        return capsules.stream().map(c -> new CapsuleRow(c.id(), c.encryptedTitle(), c.ownerWrappedKey(),
                c.keyVersion(), c.releaseDelayDays(), c.updatedAt(), c.sizeBytes(), c.uploadPending(),
                recipients.getOrDefault(c.id(), List.of()))).toList();
    }

    private static CapsuleRow row(ResultSet rs, int row) throws SQLException {
        return new CapsuleRow(rs.getObject("id", UUID.class), rs.getBytes("encrypted_title"),
                rs.getBytes("owner_wrapped_key"), rs.getInt("key_version"), rs.getInt("release_delay_days"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getObject("size_bytes", Integer.class),
                rs.getBoolean("upload_pending"), List.of());
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
