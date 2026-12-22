package kz.dlp.activation;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The tables of the second half of the process: {@code confirmation}, {@code confirmation_share},
 * {@code released_capsule} and {@code rekey_baseline}. Business times.
 */
@Repository
class ReleaseStore {

    /** One re-sealed share of a confirmation. */
    record Item(UUID capsuleId, int keyVersion, UUID recipientId, byte[] sealedShare) {
    }

    /** A released capsule: when it is AVAILABLE, whether its recipients' notices are done, and the next attempt. */
    record Released(UUID capsuleId, UUID ownerId, UUID activationId, Instant availableAt, boolean notified,
            @Nullable Instant nextNoticeAt) {
    }

    private final JdbcClient jdbc;

    ReleaseStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A person's confirmation of an episode, replacing an earlier one of the same person (counted at most once). */
    void confirm(UUID ownerId, UUID activationId, UUID personId, String issuedAt, byte[] signature, List<Item> items,
            boolean counted, Instant now) {
        jdbc.sql("delete from confirmation where owner_id = ? and activation_id = ? and person_id = ?")
                .params(ownerId, activationId, personId).update();
        jdbc.sql("""
                insert into confirmation (owner_id, activation_id, person_id, issued_at, signature, received_at,
                                          counted)
                values (?, ?, ?, ?, ?, ?, ?)""")
                .params(ownerId, activationId, personId, issuedAt, signature, utc(now), counted).update();
        for (Item item : items) {
            jdbc.sql("""
                    insert into confirmation_share (owner_id, activation_id, person_id, capsule_id, key_version,
                                                    recipient_id, sealed_share)
                    values (?, ?, ?, ?, ?, ?, ?)""")
                    .params(ownerId, activationId, personId, item.capsuleId(), item.keyVersion(), item.recipientId(),
                            item.sealedShare())
                    .update();
        }
    }

    boolean withdraw(UUID ownerId, UUID activationId, UUID personId) {
        return jdbc.sql("delete from confirmation where owner_id = ? and activation_id = ? and person_id = ?")
                .params(ownerId, activationId, personId).update() > 0;
    }

    boolean confirmed(UUID ownerId, UUID activationId, UUID personId) {
        return jdbc.sql("""
                select exists (select 1 from confirmation where owner_id = ? and activation_id = ? and person_id = ?)""")
                .params(ownerId, activationId, personId).query(Boolean.class).single();
    }

    /** Whether the person's stored confirmation counts towards the start of the waiting period. */
    boolean counted(UUID ownerId, UUID activationId, UUID personId) {
        return jdbc.sql("""
                select exists (select 1 from confirmation
                                where owner_id = ? and activation_id = ? and person_id = ? and counted)""")
                .params(ownerId, activationId, personId).query(Boolean.class).single();
    }

    /** The confirmations that count towards the start of the waiting period. */
    int count(UUID ownerId, UUID activationId) {
        return jdbc.sql("select count(*) from confirmation where owner_id = ? and activation_id = ? and counted")
                .params(ownerId, activationId).query(Integer.class).single();
    }

    /** Deletes the confirmations of an episode with their shares (FR-ACT-10). */
    void deleteConfirmations(UUID ownerId, UUID activationId) {
        jdbc.sql("delete from confirmation where owner_id = ? and activation_id = ?").params(ownerId, activationId)
                .update();
    }

    /** The shares sealed to this recipient for this capsule and key version, one per trusted person. */
    List<byte[]> sharesFor(UUID ownerId, UUID activationId, UUID capsuleId, int keyVersion, UUID recipientId) {
        return jdbc.sql("""
                select sealed_share from confirmation_share
                 where owner_id = ? and activation_id = ? and capsule_id = ? and key_version = ? and recipient_id = ?
                 order by person_id""")
                .params(ownerId, activationId, capsuleId, keyVersion, recipientId)
                .query((rs, row) -> rs.getBytes(1)).list();
    }

    /** Releases a capsule to the recipients who have enough of its shares to rebuild the key (review of #63). */
    void release(UUID capsuleId, UUID ownerId, UUID activationId, Instant availableAt, List<UUID> recipients) {
        jdbc.sql("""
                insert into released_capsule (capsule_id, owner_id, activation_id, available_at) values (?, ?, ?, ?)
                on conflict (capsule_id) do nothing""")
                .params(capsuleId, ownerId, activationId, utc(availableAt)).update();
        for (UUID recipient : recipients) {
            jdbc.sql("insert into released_recipient (capsule_id, person_id) values (?, ?) on conflict do nothing")
                    .params(capsuleId, recipient).update();
        }
    }

    /** Whether the capsule was released to this recipient. */
    boolean releasedTo(UUID capsuleId, UUID personId) {
        return jdbc.sql("select exists (select 1 from released_recipient where capsule_id = ? and person_id = ?)")
                .params(capsuleId, personId).query(Boolean.class).single();
    }

    /** The recipients of a released capsule who were not told yet. */
    List<UUID> notToldYet(UUID capsuleId) {
        return jdbc.sql("""
                select person_id from released_recipient where capsule_id = ? and notified_at is null
                 order by person_id""")
                .param(capsuleId).query(UUID.class).list();
    }

    void told(UUID capsuleId, UUID personId, Instant now) {
        jdbc.sql("update released_recipient set notified_at = ? where capsule_id = ? and person_id = ?")
                .params(utc(now), capsuleId, personId).update();
    }

    void nextNotice(UUID capsuleId, Instant at) {
        jdbc.sql("update released_capsule set next_notice_at = ? where capsule_id = ?").params(utc(at), capsuleId)
                .update();
    }

    Optional<Released> released(UUID capsuleId) {
        return jdbc.sql("""
                select capsule_id, owner_id, activation_id, available_at, notified, next_notice_at
                  from released_capsule where capsule_id = ?""")
                .param(capsuleId)
                .query((rs, row) -> {
                    OffsetDateTime next = rs.getObject("next_notice_at", OffsetDateTime.class);
                    return new Released(rs.getObject("capsule_id", UUID.class), rs.getObject("owner_id", UUID.class),
                            rs.getObject("activation_id", UUID.class),
                            rs.getObject("available_at", OffsetDateTime.class).toInstant(), rs.getBoolean("notified"),
                            next == null ? null : next.toInstant());
                })
                .optional();
    }

    void markNotified(UUID capsuleId) {
        jdbc.sql("update released_capsule set notified = true where capsule_id = ?").param(capsuleId).update();
    }

    /** The current key versions of the owner's capsules at a cancellation (FR-CRY-18). */
    void saveRekeyBaseline(UUID ownerId) {
        jdbc.sql("""
                insert into rekey_baseline (owner_id, capsule_id, key_version)
                select owner_id, id, key_version from capsule where owner_id = ? and key_version > 0
                on conflict (owner_id, capsule_id) do update set key_version = excluded.key_version""")
                .param(ownerId).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
