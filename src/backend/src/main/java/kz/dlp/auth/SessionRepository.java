package kz.dlp.auth;

import static kz.dlp.auth.OwnerRepository.utc;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Owner sessions ({@code owner_session}, V1), found by the SHA-256 of the cookie value. */
@Repository
class SessionRepository {

    record Session(UUID ownerId, byte[] csrfHash, Instant createdAt, Instant expiresAt) {
    }

    private final JdbcClient jdbc;

    SessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void create(byte[] tokenHash, UUID ownerId, byte[] csrfHash, Instant createdAt, Instant expiresAt) {
        jdbc.sql("insert into owner_session (token_hash, owner_id, csrf_hash, created_at, expires_at) "
                        + "values (?, ?, ?, ?, ?)")
                .params(tokenHash, ownerId, csrfHash, utc(createdAt), utc(expiresAt)).update();
    }

    Optional<Session> findValid(byte[] tokenHash, Instant now) {
        return jdbc.sql("select owner_id, csrf_hash, created_at, expires_at from owner_session "
                        + "where token_hash = ? and expires_at > ?")
                .params(tokenHash, utc(now))
                .query((rs, row) -> new Session(rs.getObject("owner_id", UUID.class), rs.getBytes("csrf_hash"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("expires_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    void extend(byte[] tokenHash, Instant expiresAt) {
        jdbc.sql("update owner_session set expires_at = ? where token_hash = ?")
                .params(utc(expiresAt), tokenHash).update();
    }

    void replaceCsrf(byte[] tokenHash, byte[] csrfHash) {
        jdbc.sql("update owner_session set csrf_hash = ? where token_hash = ?").params(csrfHash, tokenHash).update();
    }

    void delete(byte[] tokenHash) {
        jdbc.sql("delete from owner_session where token_hash = ?").param(tokenHash).update();
    }

    void deleteAllOf(UUID ownerId) {
        jdbc.sql("delete from owner_session where owner_id = ?").param(ownerId).update();
    }

    void deleteOthersOf(UUID ownerId, byte[] keep) {
        jdbc.sql("delete from owner_session where owner_id = ? and token_hash <> ?").params(ownerId, keep).update();
    }

    void deleteExpired(Instant now) {
        jdbc.sql("delete from owner_session where expires_at <= ?").param(utc(now)).update();
    }
}
