package kz.dlp;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.dlp.shared.crypto.Tokens;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Owners with a session, written straight into the database, for tests of operations behind login: registration and
 * login have their own tests (AuthTests), and Argon2id would only slow these down. Also a short way past the bot and
 * the Mini App, where a person accepts an invitation (their own tests: InvitationsTests) or changes their key (DIP-42).
 */
public final class TestOwners {

    private static final SecureRandom RANDOM = new SecureRandom();

    private TestOwners() {
    }

    /** An owner and the two cookies of one session. */
    public record Owner(UUID id, String session, String csrf) {

        /** Headers of a request with this session and its CSRF token. */
        public String[] headers(String... more) {
            String[] all = new String[4 + more.length];
            all[0] = "Cookie";
            all[1] = "DL_SESSION=" + session + "; DL_CSRF=" + csrf;
            all[2] = "X-DL-CSRF";
            all[3] = csrf;
            System.arraycopy(more, 0, all, 4, more.length);
            return all;
        }
    }

    /** A new owner named Alexei, with a session that starts at {@code now}. */
    public static Owner create(JdbcClient jdbc, Instant now) {
        return create(jdbc, now, "Alexei");
    }

    /** A new owner with this name, or none, and a session that starts at {@code now}. */
    public static Owner create(JdbcClient jdbc, Instant now, @Nullable String name) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into owner (id, email, kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt, auth_key_hash,
                                   recovery_auth_key_hash, public_key, encrypted_account_key,
                                   encrypted_account_key_by_recovery_key, encrypted_private_key, language, created_at,
                                   name)
                values (?, ?, 'argon2id13', 2, 19922944, ?, 'not-a-hash', 'not-a-hash', ?, ?, ?, ?, 'ru', ?, ?)""")
                .params(id, "owner-" + id + "@example.kz", bytes(16), bytes(32), bytes(61), bytes(61), bytes(93),
                        utc(now), name)
                .update();
        return login(jdbc, id, now);
    }

    /** A new session of an existing owner, for example after a test moved the clock past the last one. */
    public static Owner login(JdbcClient jdbc, UUID ownerId, Instant now) {
        Tokens.Issued session = Tokens.issue();
        Tokens.Issued csrf = Tokens.issue();
        jdbc.sql("""
                insert into owner_session (token_hash, owner_id, csrf_hash, created_at, expires_at)
                values (?, ?, ?, ?, ?)""")
                .params(session.hash(), ownerId, csrf.hash(), utc(now), utc(now.plus(Duration.ofMinutes(30))))
                .update();
        return new Owner(ownerId, session.value(), csrf.value());
    }

    /** The short way past the bot and the Mini App: the person accepts with a new Telegram contact and this key. */
    public static void accept(JdbcClient jdbc, UUID personId, byte[] publicKey, Instant now) {
        UUID contactId = UUID.randomUUID();
        jdbc.sql("insert into contact (id, telegram_user_id, public_key, created_at) values (?, ?, ?, ?)")
                .params(contactId, RANDOM.nextLong(1, Long.MAX_VALUE), publicKey, utc(now)).update();
        jdbc.sql("""
                update person set contact_id = ?, invitation = 'ACCEPTED', invitation_token_hash = null where id = ?""")
                .params(contactId, personId).update();
    }

    /** The short way past the Mini App: the person declines (the name and phone stay, unlike a real decline). */
    public static void decline(JdbcClient jdbc, UUID personId) {
        jdbc.sql("update person set invitation = 'DECLINED', invitation_token_hash = null where id = ?")
                .param(personId).update();
    }

    /** What the Mini App will do (DIP-42): the person's contact gets a new key, for every owner at once. */
    public static void changeKey(JdbcClient jdbc, UUID personId, byte[] publicKey) {
        jdbc.sql("update contact set public_key = ?, key_lost = false where id = (select contact_id from person where id = ?)")
                .params(publicKey, personId).update();
    }

    /** What the Mini App will do (DIP-42): the person reports the key lost. */
    public static void loseKey(JdbcClient jdbc, UUID personId) {
        jdbc.sql("update contact set key_lost = true where id = (select contact_id from person where id = ?)")
                .param(personId).update();
    }

    public static byte[] bytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
