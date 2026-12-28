package kz.dlp.auth;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Accounts ({@code owner}) and pending registrations ({@code pending_registration}). */
@Repository
class OwnerRepository {

    private static final String COLUMNS = """
            email, kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt, auth_key_hash,
            recovery_auth_key_hash, public_key, encrypted_account_key, encrypted_account_key_by_recovery_key,
            encrypted_private_key, language, time_zone""";
    private static final String OWNER_COLUMNS = "id, name, " + COLUMNS;
    // A pending registration keeps the owner ID that the browser chose in owner_id.
    private static final String REGISTRATION_COLUMNS = "owner_id, " + COLUMNS;
    // A registration has no name yet: the owner sets it after confirming (PATCH /account).
    private static final String REGISTRATION_AS_OWNER = "owner_id as id, null as name, " + COLUMNS;

    private final JdbcClient jdbc;

    OwnerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Owner> findByEmail(String email) {
        return jdbc.sql("select " + OWNER_COLUMNS + " from owner where email = ?")
                .param(email).query(OwnerRepository::owner).optional();
    }

    Optional<Owner> findById(UUID id) {
        return jdbc.sql("select " + OWNER_COLUMNS + " from owner where id = ?")
                .param(id).query(OwnerRepository::owner).optional();
    }

    /** Creates the account of a registration; {@code false} when its address or owner ID already has one. */
    boolean create(Owner owner, Instant now) {
        // A new account has no name yet: the owner sets it with PATCH /account.
        return jdbc.sql("insert into owner (id, " + COLUMNS + ", created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing")
                .params(owner.id(), owner.email(), owner.kdf().algorithm(), owner.kdf().opsLimit(),
                        owner.kdf().memLimitBytes(), owner.kdf().salt(), owner.authKeyHash(),
                        owner.recoveryAuthKeyHash(), owner.publicKey(), owner.encryptedAccountKey(),
                        owner.encryptedAccountKeyByRecoveryKey(), owner.encryptedPrivateKey(), owner.language(),
                        owner.timeZone(), utc(now))
                .update() == 1;
    }

    /** A new master password: new KDF parameters, a new hash of the authentication key and a new wrapped account key. */
    /**
     * Locks the owner's row until the transaction ends and returns the current hash of the authentication key, or
     * null if the account is gone. Login and every change of the key take this lock, so a login checked with an old
     * key can never create a session after a password change or recovery (review of #52).
     */
    @Nullable String lockAuthKeyHash(UUID id) {
        return jdbc.sql("select auth_key_hash from owner where id = ? for update").param(id).query(String.class)
                .optional().orElse(null);
    }

    void changePassword(UUID id, Kdf kdf, String authKeyHash, byte[] encryptedAccountKey) {
        jdbc.sql("""
                update owner set kdf_algorithm = ?, kdf_ops_limit = ?, kdf_mem_limit_bytes = ?, kdf_salt = ?,
                       auth_key_hash = ?, encrypted_account_key = ?
                 where id = ?""")
                .params(kdf.algorithm(), kdf.opsLimit(), kdf.memLimitBytes(), kdf.salt(), authKeyHash,
                        encryptedAccountKey, id)
                .update();
    }

    void replaceAuthKeyHash(UUID id, String authKeyHash) {
        jdbc.sql("update owner set auth_key_hash = ? where id = ?").params(authKeyHash, id).update();
    }

    /** Deletes the account; its sessions go with it (foreign key with cascade). */
    void delete(UUID id) {
        jdbc.sql("delete from owner where id = ?").param(id).update();
    }

    // Pending registrations

    void deleteExpiredRegistrations(Instant now) {
        jdbc.sql("delete from pending_registration where expires_at <= ?").param(utc(now)).update();
    }

    /** Stores a registration; one for the same address is replaced, with its link. */
    void saveRegistration(Owner registration, byte[] tokenHash, Instant now, Instant expires) {
        jdbc.sql("insert into pending_registration (" + REGISTRATION_COLUMNS + ", token_hash, created_at, expires_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "on conflict (email) do update set "
                        + "owner_id = excluded.owner_id, kdf_algorithm = excluded.kdf_algorithm, "
                        + "kdf_ops_limit = excluded.kdf_ops_limit, kdf_mem_limit_bytes = excluded.kdf_mem_limit_bytes, "
                        + "kdf_salt = excluded.kdf_salt, auth_key_hash = excluded.auth_key_hash, "
                        + "recovery_auth_key_hash = excluded.recovery_auth_key_hash, public_key = excluded.public_key, "
                        + "encrypted_account_key = excluded.encrypted_account_key, "
                        + "encrypted_account_key_by_recovery_key = excluded.encrypted_account_key_by_recovery_key, "
                        + "encrypted_private_key = excluded.encrypted_private_key, language = excluded.language, "
                        + "time_zone = excluded.time_zone, token_hash = excluded.token_hash, "
                        + "created_at = excluded.created_at, expires_at = excluded.expires_at")
                .params(registration.id(), registration.email(), registration.kdf().algorithm(),
                        registration.kdf().opsLimit(), registration.kdf().memLimitBytes(), registration.kdf().salt(),
                        registration.authKeyHash(), registration.recoveryAuthKeyHash(), registration.publicKey(),
                        registration.encryptedAccountKey(), registration.encryptedAccountKeyByRecoveryKey(),
                        registration.encryptedPrivateKey(), registration.language(), registration.timeZone(),
                        tokenHash, utc(now), utc(expires))
                .update();
    }

    /** The registration of a link that has not expired, locked until the transaction ends. */
    Optional<Owner> lockRegistrationByToken(byte[] tokenHash, Instant now) {
        return jdbc.sql("select " + REGISTRATION_AS_OWNER + " from pending_registration "
                        + "where token_hash = ? and expires_at > ? for update")
                .params(tokenHash, utc(now)).query(OwnerRepository::owner).optional();
    }

    /**
     * Gives a registration that has not expired a new link, and returns its language for the email; empty if the
     * address has none.
     */
    Optional<String> replaceRegistrationToken(String email, byte[] tokenHash, Instant now) {
        return jdbc.sql("update pending_registration set token_hash = ? where email = ? and expires_at > ? "
                        + "returning language")
                .params(tokenHash, email, utc(now)).query(String.class).optional();
    }

    void deleteRegistration(String email) {
        jdbc.sql("delete from pending_registration where email = ?").param(email).update();
    }

    private static Owner owner(ResultSet rs, int row) throws SQLException {
        return new Owner(rs.getObject("id", UUID.class), rs.getString("email"),
                new Kdf(rs.getString("kdf_algorithm"), rs.getInt("kdf_ops_limit"), rs.getLong("kdf_mem_limit_bytes"),
                        rs.getBytes("kdf_salt")),
                rs.getString("auth_key_hash"), rs.getString("recovery_auth_key_hash"), rs.getBytes("public_key"),
                rs.getBytes("encrypted_account_key"), rs.getBytes("encrypted_account_key_by_recovery_key"),
                rs.getBytes("encrypted_private_key"), rs.getString("language"), rs.getString("time_zone"),
                rs.getString("name"));
    }

    void updateName(UUID id, String name) {
        jdbc.sql("update owner set name = ? where id = ?").params(name, id).update();
    }

    static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
