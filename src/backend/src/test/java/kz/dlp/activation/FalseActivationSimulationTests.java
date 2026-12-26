package kz.dlp.activation;

import static java.time.Duration.ofDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestOwners;
import kz.dlp.TestPersons;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.activation.OwnerCase.Design;
import kz.dlp.shared.crypto.Confirmation;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/**
 * M1b (verification plan, section 9.2): false activations of living owners on the real engine, the proposed system
 * against the baseline and against the control (the baseline followed by the same waiting period), for absences of 7, 14, 30 and 60 days and trusted persons who confirm by mistake with
 * probability p when they are asked. Interval 7 days, k = 2 of n = 3, waiting period 7 days.
 *
 * <p>Each run has one owner in each design with the same absence. Only the proposed system uses the three random draws:
 * a timer asks nobody. All runs of a cell live on one timeline. The owners are written with SQL and the content and shares are random bytes: M1b
 * is about the decision, and E3 decrypts. Arming, due events, confirmations with real signatures, answers and
 * cancellations are the real ones. By default a cell has 20 runs; the measurement for the report has
 * {@code -Ddl.evaluation.runs=1000}, one absence at a time ({@code -Ddl.evaluation.absences=30}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, EvaluationConfiguration.class})
class FalseActivationSimulationTests {

    private static final int RUNS = Integer.getInteger("dl.evaluation.runs", 20);
    private static final long SEED = 20261223;
    private static final String ALL_ABSENCES = "7,14,30,60";
    /** A long measurement may run one absence at a time; the draws of a cell do not depend on the other cells. */
    private static final String ABSENCES = System.getProperty("dl.evaluation.absences", ALL_ABSENCES);
    private static final double[] MISTAKES = {0, 0.05, 0.2};
    private static final int N = 3;
    private static final int K = 2;
    /** Silence of 7 + 2 + 1 days and the answer window of the final check-in. */
    private static final Duration ASKED = ofDays(10).plusHours(1);
    private static final Duration WAITING = ofDays(7);
    private static final byte[] AUTH_KEY = TestOwners.bytes(32);
    /** The keys of the first, second and third trusted person of every owner. */
    private static final List<Ed25519PrivateKeyParameters> KEYS = IntStream.range(0, N + 1)
            .mapToObj(i -> new Ed25519PrivateKeyParameters(new SecureRandom())).toList();

    /** One owner; the last contact is the recipient. */
    private record Simulated(UUID id, UUID capsule, List<UUID> persons, List<UUID> contacts, long firstTelegram) {
    }

    private record Cell(int baseline, int waitingTimer, int hybrid, int enoughMistakes) {
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    Confirmations confirmations;

    @Autowired
    JdbcTemplate jdbc;

    private EvaluationServer server;
    private long nextTelegram = 1L << 60;

    @Test
    void theHybridReleasesOnlyAfterEnoughMistakesAndNeverWhereATimerDoesNot() {
        server = EvaluationServer.of(context);
        server.channels().outage.clear();
        server.channels().recording = false;
        var results = new EvaluationResults(
                ABSENCES.equals(ALL_ABSENCES) ? "m1b.md" : "m1b-" + ABSENCES + ".md", "Absence, days", "p", "Runs",
                "False releases, baseline", "False releases, control", "False releases, proposed", "Formula, proposed",
                "Runs with 2 or 3 mistakes drawn");
        long started = System.nanoTime();
        int hybrid = 0;
        try {
            for (int absence : Arrays.stream(ABSENCES.split(",")).mapToInt(Integer::parseInt).toArray()) {
                for (double p : MISTAKES) {
                    Cell cell = simulate(absence, p);
                    hybrid += cell.hybrid();
                    results.row(absence, p, RUNS, share(cell.baseline()), share(cell.waitingTimer()),
                            share(cell.hybrid()),
                            absence < 17 ? "0" : percent(3 * p * p * (1 - p) + p * p * p), cell.enoughMistakes());
                }
            }
        } finally {
            server.channels().recording = true;
        }
        results.row("seed " + SEED, "%.0f s".formatted((System.nanoTime() - started) / 1e9));
        if (ABSENCES.equals(ALL_ABSENCES)) {
            assertThat(hybrid).as("the simulation contains false activations of the hybrid").isPositive();
        }
    }

    private Cell simulate(int absence, double p) {
        server.begin();
        Instant start = server.clock().now();
        SplittableRandom random = new SplittableRandom(SEED + 1_000L * absence + Math.round(100 * p));
        List<boolean[]> mistakes = new ArrayList<>();
        for (int run = 0; run < RUNS; run++) {
            boolean[] draws = new boolean[N];
            for (int person = 0; person < N; person++) {
                draws[person] = random.nextDouble() < p;
            }
            mistakes.add(draws);
        }
        List<Simulated> baseline = owners(Design.BASELINE);
        List<Simulated> waitingTimer = owners(Design.WAITING_TIMER);
        List<Simulated> hybrid = owners(Design.HYBRID);
        jdbc.execute("analyze");
        baseline.forEach(owner -> server.engine().arm(owner.id()));
        waitingTimer.forEach(owner -> server.engine().arm(owner.id()));
        hybrid.forEach(owner -> server.engine().arm(owner.id()));

        Instant returns = start.plus(ofDays(absence));
        Instant asked = start.plus(ASKED);
        if (asked.isBefore(returns)) {
            server.moveTo(asked);
            for (int run = 0; run < RUNS; run++) {
                for (int person = 0; person < N; person++) {
                    // After the k-th confirmation nobody is asked any more.
                    if (mistakes.get(run)[person] && "AWAITING_CONFIRMATION".equals(state(hybrid.get(run)))) {
                        confirm(hybrid.get(run), person);
                    }
                }
            }
        }
        server.moveTo(returns);

        int baselineReleased = 0;
        int waitingTimerReleased = 0;
        int hybridReleased = 0;
        int enoughMistakes = 0;
        for (int run = 0; run < RUNS; run++) {
            boolean enough = count(mistakes.get(run)) >= K;
            boolean byTimer = releasedBeforeTheReturn(baseline.get(run), start.plus(ASKED));
            boolean byWaitingTimer = releasedBeforeTheReturn(waitingTimer.get(run), start.plus(ASKED).plus(WAITING));
            boolean byHybrid = releasedBeforeTheReturn(hybrid.get(run), start.plus(ASKED).plus(WAITING));
            assertThat(byTimer).as("baseline, absence %d", absence).isEqualTo(absence > 10);
            assertThat(byWaitingTimer).as("control, absence %d", absence).isEqualTo(absence > 17);
            assertThat(byHybrid).as("hybrid, absence %d, run %d", absence, run).isEqualTo(absence > 17 && enough);
            assertThat(!byHybrid || byTimer && byWaitingTimer).as("a false release of the hybrid is one of a timer too")
                    .isTrue();
            baselineReleased += byTimer ? 1 : 0;
            waitingTimerReleased += byWaitingTimer ? 1 : 0;
            hybridReleased += byHybrid ? 1 : 0;
            enoughMistakes += enough ? 1 : 0;
        }
        if (p == 0 || absence < 17) {
            assertThat(hybridReleased).isZero();
        }
        // The owners who came back in time stay out of the release.
        server.moveTo(returns.plus(ofDays(1)));
        assertThat(jdbc.queryForObject("select count(*) from activation_process where state = 'RELEASED'"
                + " and owner_id = any(?)", Integer.class, (Object) ids(baseline, waitingTimer, hybrid)))
                .isEqualTo(baselineReleased + waitingTimerReleased + hybridReleased);
        delete(baseline, waitingTimer, hybrid);
        return new Cell(baselineReleased, waitingTimerReleased, hybridReleased, enoughMistakes);
    }

    /** The owner is back: a release that already happened was false; otherwise the owner answers or cancels. */
    private boolean releasedBeforeTheReturn(Simulated owner, Instant expected) {
        switch (state(owner)) {
            case "RELEASED" -> {
                assertThat(server.store().history(owner.id(), null, 100).stream()
                        .filter(event -> "RELEASED".equals(event.to())).map(ActivationStore.Audit::at))
                        .containsExactly(expected);
                return true;
            }
            case "AWAITING_CONFIRMATION", "WAITING_PERIOD" -> server.engine().cancel(owner.id(), AUTH_KEY);
            default -> server.engine().checkIn(owner.id());
        }
        assertThat(state(owner)).isEqualTo("ACTIVE");
        return false;
    }

    private String state(Simulated owner) {
        return server.store().find(owner.id()).state();
    }

    /** The person's real task and a real signature; only the re-sealed share is random. */
    private void confirm(Simulated owner, int person) {
        long telegram = owner.firstTelegram() + person;
        Confirmations.Task task = confirmations.task(owner.id(), telegram);
        List<Confirmations.Item> items = task.capsules().stream().flatMap(capsule -> capsule.recipients().stream()
                .map(recipient -> new Confirmations.Item(capsule.capsuleId(), capsule.keyVersion(),
                        recipient.recipientId(), TestOwners.bytes(85)))).toList();
        String issuedAt = server.clock().now().toString();
        String activationId = task.activationId().toString();
        byte[] signature = TestPersons.sign(KEYS.get(person), new Confirmation(owner.id().toString(),
                task.trustedPersonId().toString(), activationId, issuedAt, items.stream()
                        .map(item -> new Confirmation.Item(item.capsuleId().toString(), item.keyVersion(),
                                item.recipientId().toString(), item.sealedShare())).toList()));
        confirmations.submit(owner.id(), telegram, activationId, issuedAt, items, signature);
    }

    // Owners as the API leaves them: three VERIFIED trusted persons, a recipient, and a capsule with current shares

    private List<Simulated> owners(Design design) {
        List<Simulated> owners = new ArrayList<>();
        for (int run = 0; run < RUNS; run++) {
            owners.add(new Simulated(UUID.randomUUID(), UUID.randomUUID(),
                    IntStream.range(0, N + 1).mapToObj(i -> UUID.randomUUID()).toList(),
                    IntStream.range(0, N + 1).mapToObj(i -> UUID.randomUUID()).toList(), nextTelegram));
            nextTelegram += N + 2;
        }
        if (design == Design.BASELINE) {
            owners.forEach(owner -> BaselineConfirmations.OWNERS.add(owner.id()));
        }
        if (design == Design.WAITING_TIMER) {
            owners.forEach(owner -> BaselineConfirmations.WAITING_OWNERS.add(owner.id()));
        }
        OffsetDateTime now = OffsetDateTime.ofInstant(server.clock().now(), ZoneOffset.UTC);
        // One Argon2id hash with the smallest parameters for everybody: the stored string carries its parameters, and
        // thousands of cancellations with the real ones would measure only Argon2id.
        String hash = new Argon2PasswordEncoder(16, 32, 1, 8, 1).encode(Base64.getEncoder().encodeToString(AUTH_KEY));
        batch(owners, """
                insert into owner (id, email, kdf_algorithm, kdf_ops_limit, kdf_mem_limit_bytes, kdf_salt, auth_key_hash,
                                   recovery_auth_key_hash, public_key, encrypted_account_key,
                                   encrypted_account_key_by_recovery_key, encrypted_private_key, language, created_at,
                                   name)
                values (?, ?, 'argon2id13', 2, 19922944, ?, ?, 'not-a-hash', ?, ?, ?, ?, 'ru', ?, 'Алексей')""",
                owner -> new Object[] {owner.id(), "owner-" + owner.id() + "@example.kz", new byte[16], hash,
                    new byte[32], new byte[61], new byte[61], new byte[93], now});
        batch(owners, "insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, ?)",
                owner -> new Object[] {owner.id(), owner.firstTelegram() + N + 1, now});
        batch(owners, """
                insert into activation_settings (owner_id, check_in_interval_days, check_in_time, time_zone, sms, telegram,
                                                 k, waiting_period_days, updated_at)
                values (?, 7, '10:00', 'Asia/Almaty', false, true, 2, 7, ?)""",
                owner -> new Object[] {owner.id(), now});
        for (int i = 0; i <= N; i++) {
            int index = i;
            byte[] key = KEYS.get(i).generatePublicKey().getEncoded();
            batch(owners, """
                    insert into contact (id, telegram_user_id, public_key, language, created_at)
                    values (?, ?, ?, 'ru', ?)""",
                    owner -> new Object[] {owner.contacts().get(index), owner.firstTelegram() + index, key, now});
            batch(owners, """
                    insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation,
                                        invitation_expires_at, contact_id, verified_public_key, created_at)
                    values (?, ?, 'Айгерим', ?, ?, ?, 'ACCEPTED', ?, ?, ?, ?)""",
                    owner -> new Object[] {owner.persons().get(index), owner.id(), "+7703000000" + index, index < N,
                        index == N, now, owner.contacts().get(index), key, now});
        }
        batch(owners, """
                insert into capsule (id, owner_id, encrypted_title, owner_wrapped_key, key_version, release_delay_days,
                                     created_at, updated_at)
                values (?, ?, ?, ?, 1, 0, ?, ?)""",
                owner -> new Object[] {owner.capsule(), owner.id(), new byte[45], new byte[61], now, now});
        batch(owners, "insert into capsule_recipient (capsule_id, person_id) values (?, ?)",
                owner -> new Object[] {owner.capsule(), owner.persons().get(N)});
        byte[] content = "ciphertext-of-the-capsule-content".getBytes(StandardCharsets.US_ASCII);
        batch(owners, """
                insert into capsule_content (id, capsule_id, key_version, content, size_bytes, committed, created_at)
                values (?, ?, 1, ?, ?, true, ?)""",
                owner -> new Object[] {UUID.randomUUID(), owner.capsule(), content, content.length, now});
        batch(owners, """
                insert into share_set (capsule_id, key_version, k, n, scheme, created_at)
                values (?, 1, 2, 3, 'shamir', ?)""",
                owner -> new Object[] {owner.capsule(), now});
        for (int i = 0; i < N; i++) {
            int index = i;
            byte[] key = KEYS.get(i).generatePublicKey().getEncoded();
            batch(owners, """
                    insert into sealed_share (capsule_id, person_id, sealed_to_key, sealed_share)
                    values (?, ?, ?, ?)""",
                    owner -> new Object[] {owner.capsule(), owner.persons().get(index), key, new byte[85]});
        }
        return owners;
    }

    private interface Row {
        Object[] of(Simulated owner);
    }

    private void batch(List<Simulated> owners, String sql, Row row) {
        jdbc.batchUpdate(sql, owners.stream().map(row::of).toList());
    }

    // The next cell starts with empty tables, so its events are as fast as those of the first one.
    private void delete(List<Simulated> baseline, List<Simulated> waitingTimer, List<Simulated> hybrid) {
        jdbc.update("delete from owner where id = any(?)", (Object) ids(baseline, waitingTimer, hybrid));
        for (List<Simulated> owners : List.of(baseline, waitingTimer, hybrid)) {
            jdbc.update("delete from contact where id = any(?)", (Object) owners.stream()
                    .flatMap(owner -> owner.contacts().stream()).toArray(UUID[]::new));
            owners.forEach(owner -> BaselineConfirmations.OWNERS.remove(owner.id()));
            owners.forEach(owner -> BaselineConfirmations.WAITING_OWNERS.remove(owner.id()));
        }
    }

    @SafeVarargs
    private static UUID[] ids(List<Simulated>... designs) {
        return Stream.of(designs).flatMap(List::stream).map(Simulated::id).toArray(UUID[]::new);
    }

    // The report

    private static int count(boolean[] draws) {
        int count = 0;
        for (boolean draw : draws) {
            count += draw ? 1 : 0;
        }
        return count;
    }

    /** For example "104 (10.4%, 8.7-12.4%)": the count, the proportion and its 95% Wilson interval. */
    private static String share(int count) {
        double z = 1.959964;
        double proportion = (double) count / RUNS;
        double center = (proportion + z * z / (2 * RUNS)) / (1 + z * z / RUNS);
        double half = z / (1 + z * z / RUNS)
                * Math.sqrt(proportion * (1 - proportion) / RUNS + z * z / (4.0 * RUNS * RUNS));
        return count + " (" + percent(proportion) + ", " + percent(Math.max(0, center - half)) + " to "
                + percent(Math.min(1, center + half)) + ")";
    }

    private static String percent(double value) {
        return String.format(Locale.ROOT, "%.2f%%", 100 * value);
    }
}
