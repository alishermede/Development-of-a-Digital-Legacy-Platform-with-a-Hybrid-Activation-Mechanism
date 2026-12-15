package kz.dlp;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The Flyway migrations on PostgreSQL 18: they apply, and the constraints do what their comments say. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DatabaseMigrationTests {

    static final OffsetDateTime CREATED = OffsetDateTime.parse("2026-12-24T09:00:00Z");

    @Autowired
    Flyway flyway;

    @Autowired
    JdbcClient jdbc;

    @Test
    void everyMigrationIsApplied() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied())
                .allSatisfy(migration -> assertThat(migration.getState().isFailed()).isFalse())
                .extracting(MigrationInfo::getVersion)
                .extracting(version -> version.getVersion())
                .contains("1", "2");
    }

    @Test
    void emailIsUnique() {
        String email = uniqueEmail();
        insertOwner(UUID.randomUUID(), email, Map.of());

        assertThatThrownBy(() -> insertOwner(UUID.randomUUID(), email, Map.of()))
                .isInstanceOf(DuplicateKeyException.class)
                .as("the error, which may reach the log, has no value of the row (NFR-SEC-07)")
                .hasMessageContaining("owner_email_key")
                .hasMessageNotContaining(email);
    }

    @Test
    void caseBeforeTheAtSignMakesAnotherAccount() {
        String local = "Owner-" + UUID.randomUUID();
        insertOwner(UUID.randomUUID(), local + "@example.kz", Map.of());

        insertOwner(UUID.randomUUID(), local.toLowerCase(Locale.ROOT) + "@example.kz", Map.of());

        long accounts = jdbc.sql("select count(*) from owner where lower(email) = lower(:email)")
                .param("email", local + "@example.kz").query(Long.class).single();
        assertThat(accounts).isEqualTo(2);
    }

    static Stream<Arguments> valuesOutsideTheContract() {
        return Stream.of(
                Arguments.of("kdf_algorithm", "argon2i13"),
                Arguments.of("kdf_ops_limit", 1),
                Arguments.of("kdf_mem_limit_bytes", 19_922_943L),
                Arguments.of("kdf_salt", new byte[15]),
                Arguments.of("public_key", new byte[31]),
                Arguments.of("language", "en"),
                Arguments.of("email", "owner @example.kz"),
                Arguments.of("email", " owner@example.kz"),
                Arguments.of("email", "владелец@example.kz"),
                Arguments.of("email", "owner@пример.kz"),
                Arguments.of("email", "owner@sub@example.kz"),
                Arguments.of("email", "owner@Example.kz"),
                Arguments.of("email", "@example.kz"),
                Arguments.of("email", null),
                Arguments.of("auth_key_hash", null));
    }

    @ParameterizedTest
    @MethodSource("valuesOutsideTheContract")
    void ownerRejectsValuesOutsideTheContract(String column, Object value) {
        Map<String, Object> override = new HashMap<>();
        override.put(column, value);

        assertThatThrownBy(() -> insertOwner(UUID.randomUUID(), uniqueEmail(), override))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(column);
    }

    @ParameterizedTest
    @MethodSource("valuesOutsideTheContract")
    void pendingRegistrationRejectsTheSameValues(String column, Object value) {
        Map<String, Object> override = new HashMap<>();
        override.put(column, value);

        assertThatThrownBy(() -> insertRegistration(uniqueEmail(), randomHash(), override))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(column);
    }

    @Test
    void pendingRegistrationKeepsOneLinkPerAddressAndOnlyItsHash() {
        String email = uniqueEmail();
        byte[] token = randomHash();
        insertRegistration(email, token, Map.of());

        assertThatThrownBy(() -> insertRegistration(email, randomHash(), Map.of()))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> insertRegistration(uniqueEmail(), token, Map.of()))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> insertRegistration(uniqueEmail(), new byte[31], Map.of()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("token_hash");
        assertThatThrownBy(() -> insertRegistration(uniqueEmail(), randomHash(), Map.of("expires_at", CREATED)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("expiry");
    }

    @Test
    void sessionKeepsOnlyHashesAndAValidLifetime() {
        UUID owner = UUID.randomUUID();
        insertOwner(owner, uniqueEmail(), Map.of());

        assertThatThrownBy(() -> insertSession(owner, new byte[31], CREATED.plusHours(1)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("token_hash");
        assertThatThrownBy(() -> insertSession(owner, randomHash(), CREATED))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("expiry");
        assertThatThrownBy(() -> insertSession(UUID.randomUUID(), randomHash(), CREATED.plusHours(1)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("owner_id");
    }

    @Test
    void deletingAnOwnerEndsTheirSessions() {
        UUID owner = UUID.randomUUID();
        insertOwner(owner, uniqueEmail(), Map.of());
        insertSession(owner, randomHash(), CREATED.plusHours(1));
        insertSession(owner, randomHash(), CREATED.plusHours(1));

        jdbc.sql("delete from owner where id = :id").param("id", owner).update();

        long sessions = jdbc.sql("select count(*) from owner_session where owner_id = :id")
                .param("id", owner).query(Long.class).single();
        assertThat(sessions).isZero();
    }

    private void insertOwner(UUID id, String email, Map<String, Object> overrides) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("email", email);
        values.put("kdf_algorithm", "argon2id13");
        values.put("kdf_ops_limit", 3);
        values.put("kdf_mem_limit_bytes", 67_108_864L);
        values.put("kdf_salt", new byte[16]);
        values.put("auth_key_hash", "slow-hash");
        values.put("recovery_auth_key_hash", "slow-hash");
        values.put("public_key", new byte[32]);
        values.put("encrypted_account_key", new byte[61]);
        values.put("encrypted_account_key_by_recovery_key", new byte[61]);
        values.put("encrypted_private_key", new byte[93]);
        values.put("language", "ru");
        values.put("created_at", CREATED);
        values.putAll(overrides);
        insert("owner", values);
    }

    private void insertRegistration(String email, byte[] tokenHash, Map<String, Object> overrides) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("owner_id", UUID.randomUUID());
        values.put("email", email);
        values.put("kdf_algorithm", "argon2id13");
        values.put("kdf_ops_limit", 3);
        values.put("kdf_mem_limit_bytes", 67_108_864L);
        values.put("kdf_salt", new byte[16]);
        values.put("auth_key_hash", "slow-hash");
        values.put("recovery_auth_key_hash", "slow-hash");
        values.put("public_key", new byte[32]);
        values.put("encrypted_account_key", new byte[61]);
        values.put("encrypted_account_key_by_recovery_key", new byte[61]);
        values.put("encrypted_private_key", new byte[93]);
        values.put("language", "ru");
        values.put("token_hash", tokenHash);
        values.put("created_at", CREATED);
        values.put("expires_at", CREATED.plusHours(24));
        values.putAll(overrides);
        insert("pending_registration", values);
    }

    private void insertSession(UUID owner, byte[] tokenHash, OffsetDateTime expiresAt) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("token_hash", tokenHash);
        values.put("owner_id", owner);
        values.put("csrf_hash", randomHash());
        values.put("created_at", CREATED);
        values.put("expires_at", expiresAt);
        insert("owner_session", values);
    }

    private void insert(String table, Map<String, Object> values) {
        String columns = String.join(", ", values.keySet());
        String parameters = values.keySet().stream().map(column -> ":" + column).collect(joining(", "));
        jdbc.sql("insert into " + table + " (" + columns + ") values (" + parameters + ")").params(values).update();
    }

    private static byte[] randomHash() {
        byte[] hash = new byte[32];
        ThreadLocalRandom.current().nextBytes(hash);
        return hash;
    }

    private static String uniqueEmail() {
        return "owner-" + UUID.randomUUID() + "@example.kz";
    }
}
