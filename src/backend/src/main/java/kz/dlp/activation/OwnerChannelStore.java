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
 * The tables of the owner's channels: {@code owner_telegram}, {@code owner_telegram_link}, {@code owner_phone},
 * {@code owner_phone_code} and {@code owner_channel_request}. The owner's language for the code SMS is read from
 * {@code owner} of the auth module.
 */
@Repository
class OwnerChannelStore {

    private final JdbcClient jdbc;

    OwnerChannelStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Nullable Long telegramUser(UUID ownerId) {
        return jdbc.sql("select telegram_user_id from owner_telegram where owner_id = ?").param(ownerId)
                .query(Long.class).optional().orElse(null);
    }

    Optional<UUID> ownerOfTelegramUser(long telegramUserId) {
        return jdbc.sql("select owner_id from owner_telegram where telegram_user_id = ?").param(telegramUserId)
                .query(UUID.class).optional();
    }

    void bindTelegram(UUID ownerId, long telegramUserId, Instant now) {
        jdbc.sql("""
                insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, ?)
                on conflict (owner_id) do update set telegram_user_id = excluded.telegram_user_id,
                                                     linked_at = excluded.linked_at""")
                .params(ownerId, telegramUserId, utc(now)).update();
    }

    void unbindTelegram(UUID ownerId) {
        jdbc.sql("delete from owner_telegram where owner_id = ?").param(ownerId).update();
    }

    void saveTelegramLink(UUID ownerId, byte[] tokenHash, Instant expiresAt) {
        jdbc.sql("""
                insert into owner_telegram_link (owner_id, token_hash, expires_at) values (?, ?, ?)
                on conflict (owner_id) do update set token_hash = excluded.token_hash,
                                                     expires_at = excluded.expires_at""")
                .params(ownerId, tokenHash, utc(expiresAt)).update();
    }

    /** The owner of a link, expired or not; it decides only which owner to lock. */
    Optional<UUID> ownerOfTelegramLink(byte[] tokenHash) {
        return jdbc.sql("select owner_id from owner_telegram_link where token_hash = ?")
                .param(tokenHash).query(UUID.class).optional();
    }

    /** Uses up the owner's link; false if it has expired or is no longer the current one. */
    boolean useTelegramLink(UUID ownerId, byte[] tokenHash, Instant now) {
        return jdbc.sql("delete from owner_telegram_link where owner_id = ? and token_hash = ? and expires_at > ?")
                .params(ownerId, tokenHash, utc(now)).update() == 1;
    }

    @Nullable String phone(UUID ownerId) {
        return jdbc.sql("select phone from owner_phone where owner_id = ?").param(ownerId).query(String.class)
                .optional().orElse(null);
    }

    void savePhoneCode(UUID ownerId, String phone, byte[] codeHash, Instant expiresAt) {
        jdbc.sql("""
                insert into owner_phone_code (owner_id, phone, code_hash, expires_at, attempts) values (?, ?, ?, ?, 0)
                on conflict (owner_id) do update set phone = excluded.phone, code_hash = excluded.code_hash,
                                                     expires_at = excluded.expires_at, attempts = 0""")
                .params(ownerId, phone, codeHash, utc(expiresAt)).update();
    }

    /** A code row whose attempt was just counted. */
    record PhoneCode(String phone, byte[] codeHash) {
    }

    /** Counts an attempt in one statement, so parallel guesses cannot pass the limit; empty when none is left. */
    Optional<PhoneCode> countAttempt(UUID ownerId, Instant now, int maxAttempts) {
        return jdbc.sql("""
                update owner_phone_code set attempts = attempts + 1
                 where owner_id = ? and expires_at > ? and attempts < ?
                returning phone, code_hash""")
                .params(ownerId, utc(now), maxAttempts)
                .query((rs, row) -> new PhoneCode(rs.getString("phone"), rs.getBytes("code_hash"))).optional();
    }

    void verifyPhone(UUID ownerId, String phone, Instant now) {
        jdbc.sql("""
                insert into owner_phone (owner_id, phone, verified_at) values (?, ?, ?)
                on conflict (owner_id) do update set phone = excluded.phone, verified_at = excluded.verified_at""")
                .params(ownerId, phone, utc(now)).update();
        jdbc.sql("delete from owner_phone_code where owner_id = ?").param(ownerId).update();
    }

    void removePhone(UUID ownerId) {
        jdbc.sql("delete from owner_phone where owner_id = ?").param(ownerId).update();
        jdbc.sql("delete from owner_phone_code where owner_id = ?").param(ownerId).update();
    }

    /** Requests of this kind after {@code since}, oldest first; older rows are deleted on the way. */
    List<Instant> requestsSince(UUID ownerId, String kind, Instant since) {
        jdbc.sql("delete from owner_channel_request where owner_id = ? and kind = ? and requested_at <= ?")
                .params(ownerId, kind, utc(since)).update();
        return jdbc.sql("""
                select requested_at from owner_channel_request where owner_id = ? and kind = ?
                 order by requested_at""")
                .params(ownerId, kind).query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).list();
    }

    void recordRequest(UUID ownerId, String kind, Instant now) {
        jdbc.sql("insert into owner_channel_request (owner_id, kind, requested_at) values (?, ?, ?)")
                .params(ownerId, kind, utc(now)).update();
    }

    String ownerLanguage(UUID ownerId) {
        return jdbc.sql("select language from owner where id = ?").param(ownerId).query(String.class).single();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
