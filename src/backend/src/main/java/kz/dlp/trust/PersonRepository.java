package kz.dlp.trust;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The tables {@code person}, {@code contact} (read only here) and {@code invitation_send}. */
@Repository
class PersonRepository {

    /** One person of an owner, with the current key of their contact. */
    record PersonRow(UUID id, UUID ownerId, @Nullable String name, @Nullable String phone, boolean trustedPerson,
            boolean recipient, String invitation, Instant invitationExpiresAt, byte @Nullable [] currentKey,
            boolean keyLost, byte @Nullable [] verifiedKey) {

        /** Key status of the contract (FR-CRY-17): VERIFIED only while the verified key is the current key. */
        String keyStatus() {
            if (currentKey == null) {
                return "NONE";
            }
            if (keyLost) {
                return "LOST";
            }
            return verifiedKey != null && Arrays.equals(verifiedKey, currentKey) ? "VERIFIED" : "UNVERIFIED";
        }

        /**
         * The person declined, or their name was deleted (FR-INV-08): the entry stays in the owner's list until the
         * owner deletes it, but this person can no longer be a recipient and takes no place in the limits.
         */
        boolean gone() {
            return "DECLINED".equals(invitation) || name == null;
        }

        /** Invitation status of the contract; EXPIRED is not stored. */
        String invitationStatus(Instant now) {
            return "SENT".equals(invitation) && !invitationExpiresAt.isAfter(now) ? "EXPIRED" : invitation;
        }
    }

    private static final String SELECT = """
            select p.id, p.owner_id, p.name, p.phone, p.trusted_person, p.recipient, p.invitation,
                   p.invitation_expires_at, c.public_key, coalesce(c.key_lost, false) as key_lost,
                   p.verified_public_key
              from person p left join contact c on c.id = p.contact_id
            """;

    private final JdbcClient jdbc;

    PersonRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<PersonRow> findByOwner(UUID ownerId) {
        return jdbc.sql(SELECT + " where p.owner_id = ? order by p.created_at, p.id").param(ownerId)
                .query(PersonRepository::row).list();
    }

    Optional<PersonRow> find(UUID ownerId, UUID personId) {
        return jdbc.sql(SELECT + " where p.owner_id = ? and p.id = ?").params(ownerId, personId)
                .query(PersonRepository::row).optional();
    }

    boolean phoneTaken(UUID ownerId, String phone) {
        return jdbc.sql("select exists (select 1 from person where owner_id = ? and phone = ?)")
                .params(ownerId, phone).query(Boolean.class).single();
    }

    void insert(UUID id, UUID ownerId, String name, String phone, boolean trustedPerson, boolean recipient,
            byte[] tokenHash, Instant expiresAt, Instant now) {
        jdbc.sql("""
                insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation,
                                    invitation_token_hash, invitation_expires_at, created_at)
                values (?, ?, ?, ?, ?, ?, 'SENT', ?, ?, ?)""")
                .params(id, ownerId, name, phone, trustedPerson, recipient, tokenHash, utc(expiresAt), utc(now))
                .update();
    }

    void update(UUID personId, @Nullable String name, boolean trustedPerson, boolean recipient) {
        jdbc.sql("update person set name = ?, trusted_person = ?, recipient = ? where id = ?")
                .params(name, trustedPerson, recipient, personId).update();
    }

    void delete(UUID personId) {
        jdbc.sql("delete from person where id = ?").param(personId).update();
    }

    /** A new invitation link: the old token stops working. */
    void replaceInvitation(UUID personId, byte[] tokenHash, Instant expiresAt) {
        jdbc.sql("update person set invitation_token_hash = ?, invitation_expires_at = ? where id = ?")
                .params(tokenHash, utc(expiresAt), personId).update();
    }

    void markVerified(UUID personId, byte[] publicKey) {
        jdbc.sql("update person set verified_public_key = ? where id = ?").params(publicKey, personId).update();
    }

    /**
     * Whether a capsule lists the person as a recipient. Reads the capsules module's table directly: capsules
     * depends on trust, so trust cannot call it.
     */
    boolean isRecipientOfACapsule(UUID personId) {
        return jdbc.sql("select exists (select 1 from capsule_recipient where person_id = ?)")
                .param(personId).query(Boolean.class).single();
    }

    /**
     * Invitations of the owner in the 24 hours before {@code now}, oldest first; older rows are deleted on the way.
     */
    List<Instant> invitationsSince(UUID ownerId, Instant since) {
        jdbc.sql("delete from invitation_send where owner_id = ? and sent_at <= ?").params(ownerId, utc(since))
                .update();
        return jdbc.sql("select sent_at from invitation_send where owner_id = ? order by sent_at")
                .param(ownerId).query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).list();
    }

    void recordInvitation(UUID ownerId, Instant now) {
        jdbc.sql("insert into invitation_send (owner_id, sent_at) values (?, ?)").params(ownerId, utc(now)).update();
    }

    private static PersonRow row(ResultSet rs, int row) throws SQLException {
        return new PersonRow(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                rs.getString("name"), rs.getString("phone"), rs.getBoolean("trusted_person"),
                rs.getBoolean("recipient"), rs.getString("invitation"),
                rs.getObject("invitation_expires_at", OffsetDateTime.class).toInstant(), rs.getBytes("public_key"),
                rs.getBoolean("key_lost"), rs.getBytes("verified_public_key"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
