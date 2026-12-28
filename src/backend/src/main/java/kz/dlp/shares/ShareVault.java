package kz.dlp.shares;

import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sealed shares of capsule keys (FR-CRY-05): one share set per capsule, for its current key version, with one
 * sealed share per trusted person. The server cannot open a share; it keeps the key each share was sealed to, so a
 * later key change shows that the set is out of date (FR-CRY-17), and the recipients the shares name with their keys
 * (FR-CRY-19). Callers hold the owner lock.
 */
@Component
public class ShareVault {

    /** One share: the trusted person, the verified key it was sealed to and the sealed bytes. */
    public record SealedShare(UUID personId, byte[] sealedToKey, byte[] sealedShare) {
    }

    /**
     * A stored share set without the share bytes: version, k, n, the key each holder's share was sealed to and the key
     * of each recipient whom the shares name.
     */
    public record ShareSetState(int keyVersion, int k, int n, Map<UUID, byte[]> sealedTo,
            Map<UUID, byte[]> recipients) {
    }

    private final JdbcClient jdbc;

    ShareVault(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Replaces the share set of a capsule in the caller's transaction. */
    public void replace(UUID capsuleId, int keyVersion, int k, String scheme, List<SealedShare> shares,
            Map<UUID, byte[]> recipients, Instant now) {
        jdbc.sql("delete from share_set where capsule_id = ?").param(capsuleId).update();
        jdbc.sql("insert into share_set (capsule_id, key_version, k, n, scheme, created_at) values (?, ?, ?, ?, ?, ?)")
                .params(capsuleId, keyVersion, k, shares.size(), scheme, OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .update();
        for (SealedShare share : shares) {
            jdbc.sql("""
                    insert into sealed_share (capsule_id, person_id, sealed_to_key, sealed_share)
                    values (?, ?, ?, ?)""")
                    .params(capsuleId, share.personId(), share.sealedToKey(), share.sealedShare()).update();
        }
        recipients.forEach((personId, publicKey) -> jdbc.sql("""
                insert into share_recipient (capsule_id, person_id, public_key) values (?, ?, ?)""")
                .params(capsuleId, personId, publicKey).update());
    }

    /** The share a trusted person holds for a capsule: its key version, the share and the key it was sealed to. */
    public record Held(int keyVersion, byte[] sealedToKey, byte[] sealedShare) {
    }

    /** The shares this person holds, by capsule ID. */
    public Map<UUID, Held> heldBy(UUID personId) {
        Map<UUID, Held> held = new HashMap<>();
        jdbc.sql("""
                select s.capsule_id, ss.key_version, s.sealed_to_key, s.sealed_share
                  from sealed_share s join share_set ss on ss.capsule_id = s.capsule_id
                 where s.person_id = ?""")
                .param(personId)
                .query((ResultSet rs) -> {
                    held.put(rs.getObject("capsule_id", UUID.class),
                            new Held(rs.getInt("key_version"), rs.getBytes("sealed_to_key"),
                                    rs.getBytes("sealed_share")));
                });
        return held;
    }

    /** The share sets of these capsules; a capsule without shares is missing from the map. */
    public Map<UUID, ShareSetState> find(Collection<UUID> capsuleIds) {
        Map<UUID, ShareSetState> sets = new HashMap<>();
        if (capsuleIds.isEmpty()) {
            return sets;
        }
        UUID[] ids = capsuleIds.toArray(UUID[]::new);
        jdbc.sql("select capsule_id, key_version, k, n from share_set where capsule_id = any(?)").param(ids)
                .query((ResultSet rs) -> {
                    sets.put(rs.getObject("capsule_id", UUID.class), new ShareSetState(rs.getInt("key_version"),
                            rs.getInt("k"), rs.getInt("n"), new HashMap<>(), new HashMap<>()));
                });
        jdbc.sql("select capsule_id, person_id, sealed_to_key from sealed_share where capsule_id = any(?)").param(ids)
                .query((ResultSet rs) -> {
                    ShareSetState set = sets.get(rs.getObject("capsule_id", UUID.class));
                    if (set != null) {
                        set.sealedTo().put(rs.getObject("person_id", UUID.class), rs.getBytes("sealed_to_key"));
                    }
                });
        jdbc.sql("select capsule_id, person_id, public_key from share_recipient where capsule_id = any(?)").param(ids)
                .query((ResultSet rs) -> {
                    ShareSetState set = sets.get(rs.getObject("capsule_id", UUID.class));
                    if (set != null) {
                        set.recipients().put(rs.getObject("person_id", UUID.class), rs.getBytes("public_key"));
                    }
                });
        return sets;
    }

    /** Deletes the shares of a person who is no longer a trusted person; their sets are then out of date. */
    public void deleteSharesOf(UUID personId) {
        jdbc.sql("delete from sealed_share where person_id = ?").param(personId).update();
    }
}
