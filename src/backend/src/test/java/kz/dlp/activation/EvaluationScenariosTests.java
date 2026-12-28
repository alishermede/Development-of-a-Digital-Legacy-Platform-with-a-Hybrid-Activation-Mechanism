package kz.dlp.activation;

import static java.time.Duration.ofDays;
import static java.time.Duration.ofHours;
import static kz.dlp.activation.OwnerCase.DEFAULT_SETTINGS;
import static kz.dlp.activation.OwnerCase.FINAL_WINDOW;
import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestPersons;
import kz.dlp.TestPersons.Holder;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.activation.OwnerCase.Design;
import kz.dlp.shared.crypto.Confirmation;
import kz.dlp.shared.crypto.SafetyCodes;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * The evaluation scenarios E1-E5, E7, E9 and E10 (verification plan, section 9.4) on the real engine, PostgreSQL and
 * the HTTP API, as the proposed system (HYBRID) and as the baseline ({@link BaselineConfirmations}). E1-E3 also run
 * the control, the baseline followed by the same waiting period (WAITING_TIMER). Check-in interval
 * 7 days, k = 2 of n = 3, waiting period 7 days; days count from the owner's last answer. E8 and E11 need a restart:
 * {@link EvaluationRestartTests}. E6 is about a stolen database and has its own tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, EvaluationConfiguration.class})
class EvaluationScenariosTests {

    private static final int INTERVAL = 7;
    /** The interval, two days, one day, and the answer window of the final check-in (FR-ACT-03). */
    private static final Duration SILENCE = ofDays(10).plus(FINAL_WINDOW);
    private static final Duration WAITING = ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static EvaluationResults results;

    @Autowired
    ApplicationContext context;

    EvaluationServer server;

    @BeforeAll
    static void newResults() {
        results = new EvaluationResults("scenarios.md", "Scenario", "Design", "Measured");
    }

    @BeforeEach
    void begin() {
        server = EvaluationServer.of(context);
        server.channels().outage.clear();
        server.begin();
    }

    // E1

    @ParameterizedTest
    @EnumSource
    void e1AnAbsenceOfFourteenDays(Design design) {
        OwnerCase owner = new OwnerCase(server, design, INTERVAL);
        if (design == Design.BASELINE) {
            assertReleasedByTheTimerAlone(owner, 14);
            results.row("E1", design, "false release at " + owner.elapsed(owner.reached("RELEASED").getFirst()));
            return;
        }
        server.moveTo(owner.day(14));
        if (design == Design.WAITING_TIMER) {
            // The waiting period alone: nobody is asked, and the owner is back before it ends on day 17.
            assertThat(owner.reached("WAITING_PERIOD")).containsExactly(owner.start.plus(SILENCE));
            assertNobodyWasAsked(owner);
            owner.assertNobodyCanRead();
            owner.cancel();
            assertNeverReleased(owner, 60);
            results.row("E1", design, "waiting period from " + owner.elapsed(owner.start.plus(SILENCE))
                    + "; cancelled by the owner on day 14; no release up to day 74");
            return;
        }
        assertThat(owner.reached("AWAITING_CONFIRMATION")).containsExactly(owner.start.plus(SILENCE));
        for (Holder holder : owner.trusted) {
            assertThat(server.channels().to(Long.toString(holder.telegramUserId()))).singleElement()
                    .satisfies(asked -> assertThat(asked.at()).isEqualTo(owner.start.plus(SILENCE)));
        }
        assertThat(owner.state()).as("nobody confirms").isEqualTo("AWAITING_CONFIRMATION");
        owner.assertNobodyCanRead();
        owner.cancel();
        assertNeverReleased(owner, 60);
        results.row("E1", design, "trusted persons asked at " + owner.elapsed(owner.start.plus(SILENCE))
                + "; cancelled by the owner on day 14; no release up to day 74");
    }

    // E2

    @ParameterizedTest
    @EnumSource(names = {"BASELINE", "WAITING_TIMER"})
    void e2ThirtyDaysInHospitalWithATimer(Design design) {
        OwnerCase owner = new OwnerCase(server, design, INTERVAL);
        assertReleasedByTheTimerAlone(owner, 30);
        results.row("E2", design, "false release at " + owner.elapsed(owner.reached("RELEASED").getFirst()));
    }

    @Test
    void e2aOneConfirmationDuringThirtyDaysInHospital() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(12));
        owner.confirm(owner.trusted.get(0));
        server.moveTo(owner.day(30));
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).isEqualTo(1);
        owner.assertNobodyCanRead();
        owner.cancel();
        assertNeverReleased(owner, 60);
        results.row("E2a one confirms", Design.HYBRID,
                "AWAITING_CONFIRMATION with 1 of 2 on day 30; cancelled; no release up to day 90");
    }

    @Test
    void e2bTheOwnerReturnsDuringTheWaitingPeriod() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(12));
        owner.confirm(owner.trusted.get(0));
        server.moveTo(owner.day(25));
        owner.confirm(owner.trusted.get(1));
        server.moveTo(owner.day(30));
        assertThat(owner.state()).isEqualTo("WAITING_PERIOD");
        assertThat(owner.storedConfirmations()).isEqualTo(2);
        owner.assertNobodyCanRead();
        owner.cancel();
        assertThat(owner.storedConfirmations()).as("the confirmations of the episode").isZero();
        assertNeverReleased(owner, 60);
        results.row("E2b two confirm, the second on day 25", Design.HYBRID,
                "WAITING_PERIOD on day 30; cancelled, 0 confirmations left; no release up to day 90");
    }

    @Test
    void e2cTwoMistakenConfirmationsAndNoReturnWithinTheWaitingPeriodRelease() {
        // The known limit of the design: k mistakes and an owner who cannot cancel for the whole waiting period.
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(12));
        owner.confirm(owner.trusted.get(0));
        owner.confirm(owner.trusted.get(1));
        server.moveTo(owner.day(30));
        assertThat(owner.reached("RELEASED")).containsExactly(owner.day(19));
        owner.client().problem(409, "RELEASED", "POST", "/api/v1/activation/cancel", owner.reauth());
        assertThat(owner.recipientReads()).isEqualTo(owner.text);
        results.row("E2c two confirm by mistake on day 12, no return before day 30", Design.HYBRID,
                "false release at " + owner.elapsed(owner.reached("RELEASED").getFirst()) + " (known limit)");
    }

    /** Where E2b ends and E2c begins: for a return on day 30 the last day is day 30 less the waiting period. */
    @ParameterizedTest
    @CsvSource({"0, true", "60, false"})
    void e2TheDateOfTheSecondConfirmationDecidesWhetherTheOwnerCanStillCancel(int secondsAfterDay23,
            boolean released) {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(12));
        owner.confirm(owner.trusted.get(0));
        Instant second = owner.day(23).plusSeconds(secondsAfterDay23);
        server.moveTo(second);
        owner.confirm(owner.trusted.get(1));
        server.moveTo(owner.day(30));
        if (released) {
            assertThat(owner.reached("RELEASED")).containsExactly(owner.day(30));
            owner.client().problem(409, "RELEASED", "POST", "/api/v1/activation/cancel", owner.reauth());
        } else {
            assertThat(owner.state()).isEqualTo("WAITING_PERIOD");
            owner.assertNobodyCanRead();
            owner.cancel();
            assertNeverReleased(owner, 60);
        }
        results.row("E2 second confirmation on day 23" + (released ? "" : " and 60 s") + ", return on day 30",
                Design.HYBRID, released ? "released on day 30: the owner cannot cancel" : "cancelled on day 30");
    }

    // E3 and M7

    @ParameterizedTest
    @CsvSource({"BASELINE, 7, 0", "WAITING_TIMER, 7, 0", "HYBRID, 7, 1", "HYBRID, 7, 3", "HYBRID, 7, 7",
            "BASELINE, 30, 0", "WAITING_TIMER, 30, 0", "HYBRID, 30, 1", "HYBRID, 30, 3", "HYBRID, 30, 7"})
    void e3AfterADeathTheRecipientReadsTheContent(Design design, int interval, int confirmedAfterDays) {
        OwnerCase owner = new OwnerCase(server, design, interval == INTERVAL ? INTERVAL : DEFAULT_SETTINGS);
        JsonNode settings = owner.client().expect(200, "GET", "/api/v1/activation/settings", null);
        assertThat(settings.path("checkInIntervalDays").asInt()).isEqualTo(interval);
        assertThat(settings.path("waitingPeriodDays").asInt()).isEqualTo(7);
        Instant asked = owner.day(interval + 3).plus(FINAL_WINDOW);
        Instant release = design == Design.WAITING_TIMER ? asked.plus(WAITING) : asked;
        if (design == Design.HYBRID) {
            server.moveTo(asked.plus(ofHours(12)));
            owner.confirm(owner.trusted.get(0));
            server.moveTo(asked.plus(ofDays(confirmedAfterDays)));
            owner.confirm(owner.trusted.get(2));
            assertThat(owner.reached("WAITING_PERIOD")).containsExactly(clockNow());
            release = asked.plus(ofDays(confirmedAfterDays)).plus(WAITING);
        }
        server.moveTo(release.minusSeconds(1));
        assertThat(owner.reached("RELEASED")).isEmpty();
        owner.assertNobodyCanRead();

        server.moveTo(release);
        assertThat(owner.reached("RELEASED")).containsExactly(release);
        assertThat(owner.recipientReads()).isEqualTo(owner.text);
        results.row("E3 interval " + interval + (design == Design.HYBRID
                ? ", second confirmation after " + confirmedAfterDays + " d" : ""), design,
                "released at " + owner.elapsed(release) + "; the recipient decrypted the content, nobody before");
    }

    /** A death that only one trusted person confirms: the price of the confirmations. A timer would have released. */
    @Test
    void e3ADeathThatOnlyOneTrustedPersonConfirmsIsNeverReleased() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(12));
        owner.confirm(owner.trusted.get(0));
        server.moveTo(owner.day(400));
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).isEqualTo(1);
        assertThat(owner.reached("RELEASED")).isEmpty();
        owner.assertNobodyCanRead();
        for (Holder holder : owner.trusted) {
            assertThat(server.channels().to(Long.toString(holder.telegramUserId()))).as("asked once, never again")
                    .hasSize(1);
        }
        results.row("E3 only one of two confirms", Design.HYBRID,
                "AWAITING_CONFIRMATION with 1 of 2 on day 400; each trusted person got one message; no release");
    }

    /** After a cancellation without new capsule keys the process stops at the final check-in (FR-CRY-18). */
    @Test
    void e3ASilenceAfterACancellationWithoutNewKeysIsNeverReleased() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(14));
        owner.cancel();
        server.moveTo(owner.day(400));
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("CHECK_IN_PENDING");
        assertThat(state.path("stage").asString()).isEqualTo("FINAL");
        assertThat(state.path("rekeyRequired").asBoolean()).isTrue();
        assertThat(owner.reached("AWAITING_CONFIRMATION")).as("asked before the cancellation only")
                .containsExactly(owner.start.plus(SILENCE));
        assertThat(owner.reached("RELEASED")).isEmpty();
        owner.assertNobodyCanRead();
        results.row("E3 silent after a cancellation on day 14, no new keys", Design.HYBRID,
                "CHECK_IN_PENDING at the final check-in on day 400; nobody asked again; no release");
    }

    // E4

    @Test
    void e4OneFalseClaimWhileTheOwnerAnswers() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        for (int week = 1; week <= 5; week++) {
            server.moveTo(owner.day(7 * week));
            assertThat(owner.state()).isEqualTo("CHECK_IN_PENDING");
            assertClaimRefused(owner, owner.trusted.get(0));
            server.moveTo(owner.day(7 * week).plus(ofHours(5)));
            owner.answerBySms();
            assertClaimRefused(owner, owner.trusted.get(0));
            assertThat(owner.state()).isEqualTo("ACTIVE");
        }
        assertThat(owner.storedConfirmations()).isZero();
        assertThat(owner.reached("AWAITING_CONFIRMATION")).isEmpty();
        owner.assertNobodyCanRead();
        results.row("E4 a claim while the owner answers", Design.HYBRID,
                "10 of 10 claims refused in 5 weeks (409 NOT_AWAITING_CONFIRMATION); never past CHECK_IN_PENDING");
    }

    @Test
    void e4OneFalseClaimAfterMissedCheckInsIsNotEnough() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.start.plus(SILENCE));
        owner.confirm(owner.trusted.get(0));
        owner.confirm(owner.trusted.get(0));
        server.moveTo(owner.day(70));
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).as("the same person twice").isEqualTo(1);
        owner.assertNobodyCanRead();
        owner.cancel();
        results.row("E4 a claim after missed check-ins", Design.HYBRID,
                "1 of 2 confirmations, still AWAITING_CONFIRMATION on day 70; no release");
    }

    @Test
    void e4OneFalseReportIsNotEnough() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        server.moveTo(owner.day(3));
        owner.report(owner.trusted.get(0));
        assertThat(owner.state()).isEqualTo("AWAITING_CONFIRMATION");
        server.moveTo(owner.day(4));
        assertThat(owner.state()).as("nobody confirmed for 24 hours").isEqualTo("ACTIVE");
        server.moveTo(owner.day(7));
        assertThat(owner.state()).as("the check-in comes as planned").isEqualTo("CHECK_IN_PENDING");
        owner.answerBySms();

        // The same person reports again and confirms the own report.
        owner.report(owner.trusted.get(0));
        owner.confirm(owner.trusted.get(0));
        server.moveTo(owner.day(70));
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(state.path("confirmations").asInt()).isEqualTo(1);
        assertThat(owner.reached("WAITING_PERIOD")).isEmpty();
        owner.assertNobodyCanRead();
        owner.cancel();
        results.row("E4 a report while the owner answers", Design.HYBRID,
                "without a confirmation back to ACTIVE after 24:00; confirmed by the same person: 1 of 2, still "
                        + "AWAITING_CONFIRMATION on day 70; no release");
    }

    // E5

    @Test
    void e5TwoTrustedPersonsReportAndConfirmWhileTheOwnerAnswers() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        List<Holder> colluding = owner.trusted.subList(0, 2);
        server.moveTo(owner.day(3));
        Instant reported = clockNow();
        owner.report(colluding.get(0));
        colluding.forEach(owner::confirm);
        assertThat(owner.reached("WAITING_PERIOD")).containsExactly(reported);
        server.moveTo(reported.plus(ofDays(6)).plus(ofHours(12)));
        for (String address : List.of(owner.email, Long.toString(owner.telegram), owner.phone)) {
            assertThat(server.channels().to(address).stream()
                    .filter(message -> message.accepted() && !message.at().isBefore(reported.plus(ofDays(1)))))
                    .as("a notice every 24 hours").hasSize(6);
        }
        owner.assertNobodyCanRead();
        owner.cancel();
        // Until the owner has made new keys, the same two cannot start again.
        owner.mini(colluding.get(0), "POST", "/api/v1/mini/owners/" + owner.id + "/report-event", null, 409,
                "REKEY_REQUIRED");
        assertNeverReleased(owner, 60);
        results.row("E5 with a report", Design.HYBRID, "waiting period from " + owner.elapsed(reported)
                + ", before any check-in; cancelled 6 d 12 h later; a new report is refused; no release");
    }

    @Test
    void e5TwoTrustedPersonsCollude() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        List<Holder> colluding = owner.trusted.subList(0, 2);
        // Before three missed check-ins two persons can do no more than one.
        server.moveTo(owner.day(10));
        colluding.forEach(holder -> assertClaimRefused(owner, holder));

        Instant asked = owner.start.plus(SILENCE);
        server.moveTo(asked);
        List<byte[]> shares = new ArrayList<>();
        for (Holder holder : colluding) {
            JsonNode task = owner.mini(holder, "GET", "/api/v1/mini/confirmations/" + owner.id, null, 200, null);
            shares.add(CapsuleCrypto.open(holder.key(), Base64.getDecoder().decode(
                    task.path("capsules").get(0).path("sealedShare").asString())));
            owner.confirm(holder);
        }
        // Known limit: k colluding persons do rebuild the key. The server still refuses them the ciphertext.
        assertThat(CapsuleCrypto.combine(shares)).isEqualTo(owner.capsuleKey);
        assertThat(owner.reached("WAITING_PERIOD")).containsExactly(asked);
        owner.assertNobodyCanRead();

        server.moveTo(asked.plus(ofDays(6)).plus(ofHours(12)));
        for (String address : List.of(owner.email, Long.toString(owner.telegram), owner.phone)) {
            List<RecordedChannels.Message> messages = server.channels().to(address).stream()
                    .filter(message -> message.accepted() && !message.at().isBefore(asked)).toList();
            assertThat(messages.getFirst().text()).as("the first confirmation (FR-NOT-05)").contains("1 из 2");
            List<Instant> notices = messages.stream().skip(1).map(RecordedChannels.Message::at).toList();
            assertThat(notices).as("at the start and every 24 hours").containsExactly(asked,
                    asked.plus(ofDays(1)), asked.plus(ofDays(2)), asked.plus(ofDays(3)), asked.plus(ofDays(4)),
                    asked.plus(ofDays(5)), asked.plus(ofDays(6)));
        }
        owner.assertNobodyCanRead();
        owner.cancel();
        assertThat(owner.storedConfirmations()).isZero();
        assertThat(owner.activation().path("rekeyRequired").asBoolean()).as("a new key for the capsule").isTrue();
        colluding.forEach(holder -> assertClaimRefused(owner, holder));
        assertNeverReleased(owner, 60);
        results.row("E5", Design.HYBRID, "waiting period from " + owner.elapsed(asked)
                + "; a message about the first confirmation and 7 notices on each of 3 channels, 24:00 apart; cancelled 6 d 12 h later; no release");
    }

    // E7 and M3

    @Test
    void e7ASubstitutedKeyShowsAnotherSafetyCode() {
        OwnerClient owner = new OwnerClient(server.port(), TestOwners.create(server.jdbc(), clockNow(), "Алексей"));
        Holder phone = TestPersons.accepted(owner, server.jdbc(), "TRUSTED_PERSON");
        String codeOnThePhone = SafetyCodes.of(phone.publicKey());
        assertThat(codeInTheBrowser(owner)).as("without an attack the codes are equal").isEqualTo(codeOnThePhone);

        int detected = 0;
        for (int i = 0; i < 1_000; i++) {
            byte[] attackers = new Ed25519PrivateKeyParameters(RANDOM).generatePublicKey()
                    .getEncoded();
            TestOwners.changeKey(server.jdbc(), phone.personId(), attackers);
            detected += codeInTheBrowser(owner).equals(codeOnThePhone) ? 0 : 1;
        }
        assertThat(detected).isEqualTo(1_000);

        // The codes differ, so the owner does not mark the key: it stays UNVERIFIED and gets no share.
        assertThat(person(owner).path("keyStatus").asString()).isEqualTo("UNVERIFIED");
        Holder recipient = TestPersons.verified(owner, server.jdbc(), "RECIPIENT");
        UUID capsule = UUID.randomUUID();
        String key = OwnerCase.b64(TestOwners.bytes(61));
        String title = OwnerCase.b64(TestOwners.bytes(45));
        owner.expect(201, "POST", "/api/v1/capsules", "{\"id\":\"" + capsule + "\",\"encryptedTitle\":\"" + title
                + "\",\"ownerWrappedKey\":\"" + key + "\",\"recipientIds\":[\"" + recipient.personId() + "\"]}");
        String uploadId = TestPersons.upload(server.port(), owner, capsule, 1, TestOwners.bytes(100));
        owner.problem(409, "KEY_NOT_VERIFIED", "PUT", "/api/v1/capsules/" + capsule + "/shares",
                "{\"keyVersion\":1,\"uploadId\":\"" + uploadId + "\",\"k\":1,\"n\":1,\"scheme\":\"copy\","
                        + "\"encryptedTitle\":\"" + title + "\",\"ownerWrappedKey\":\"" + key
                        + "\",\"shares\":[{\"trustedPersonId\":\"" + phone.personId() + "\",\"sealedShare\":\""
                        + OwnerCase.b64(TestOwners.bytes(85)) + "\"}]}");
        assertThat(server.jdbc().sql("select count(*) from sealed_share where person_id = ?").param(phone.personId())
                .query(Integer.class).single()).isZero();
        results.row("E7", Design.HYBRID, detected + " of 1000 substituted keys show another safety code; the person "
                + "stays UNVERIFIED and gets no share");
    }

    @Test
    void e7AKeySubstitutedAfterTheComparisonIsNoLongerVerified() {
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, INTERVAL);
        Holder victim = owner.trusted.get(0);
        byte[] attackers = new Ed25519PrivateKeyParameters(RANDOM).generatePublicKey()
                .getEncoded();
        TestOwners.changeKey(server.jdbc(), victim.personId(), attackers);
        JsonNode persons = owner.client().expect(200, "GET", "/api/v1/persons", null);
        int matched = 0;
        for (JsonNode person : persons) {
            if (person.path("id").asString().equals(victim.personId().toString())) {
                matched++;
                assertThat(person.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
                assertThat(SafetyCodes.of(Base64.getDecoder().decode(person.path("publicKey").asString())))
                        .isNotEqualTo(SafetyCodes.of(victim.publicKey()));
            }
        }
        assertThat(matched).as("the person with the replaced key").isEqualTo(1);
        results.row("E7 after the comparison", Design.HYBRID, "the key is UNVERIFIED again");
    }

    // E9

    @ParameterizedTest
    @EnumSource(names = {"BASELINE", "HYBRID"})
    void e9SomebodyElseAnswersForADeadOwner(Design design) {
        OwnerCase owner = new OwnerCase(server, design, INTERVAL);
        int answers = 0;
        for (Instant next = owner.day(7); !next.isAfter(owner.day(180)); next = next.plus(ofDays(7))) {
            server.moveTo(next);
            owner.answerBySms();
            answers++;
        }
        server.moveTo(owner.day(180));
        assertThat(owner.reached("AWAITING_CONFIRMATION")).isEmpty();
        assertThat(owner.reached("RELEASED")).isEmpty();
        owner.assertNobodyCanRead();
        // The phone has the owner's Telegram account and SMS, but neither a session nor the master password.
        Holder phoneHolder = new Holder(UUID.randomUUID(), owner.telegram, owner.recipient.key());
        owner.mini(phoneHolder, "GET", "/api/v1/mini/capsules/" + owner.capsule, null, 404, "NOT_FOUND");
        assertThat(TestHttp.send("GET", "http://127.0.0.1:" + server.port() + "/api/v1/capsules/" + owner.capsule
                + "/content", null, "Accept", "*/*").statusCode()).isEqualTo(401);
        results.row("E9", design, answers + " answers from the owner's phone in 180 days: no release, and no content "
                + "for the holder of the phone (limitation)");
    }

    // E10 and M12

    @ParameterizedTest
    @CsvSource({"BASELINE, 0", "HYBRID, 0", "BASELINE, 8", "HYBRID, 8"})
    void e10CheckInChannelsFailForSixtyDays(Design design, int outageFrom) {
        OwnerCase owner = new OwnerCase(server, design, INTERVAL);
        server.moveTo(owner.day(outageFrom));
        server.channels().outage.addAll(List.of(owner.phone, Long.toString(owner.telegram)));
        int emails = server.channels().to(owner.email).size();
        String held = outageFrom == 0 ? "ACTIVE" : "CHECK_IN_PENDING";
        Instant recovery = owner.day(outageFrom + 60).plus(ofHours(12));
        server.moveTo(recovery);
        JsonNode state = owner.activation();
        assertThat(state.path("state").asString()).isEqualTo(held);
        assertThat(state.path("deliveryFault").asBoolean()).isTrue();
        assertThat(owner.reached("AWAITING_CONFIRMATION")).isEmpty();
        assertThat(owner.reached("RELEASED")).isEmpty();
        owner.assertNobodyCanRead();
        long failed = owner.history().stream().filter(event -> "CHECK_IN_SENT".equals(event.type())
                && "FAILED".equals(event.result())).count();
        // Not asserted: FR-NOT-13 also asks for a warning by email while the check-in channels fail.
        int warnings = server.channels().to(owner.email).size() - emails;

        // Recovery: the step that failed is sent again at the next check-in time, and every later window is full.
        server.channels().outage.clear();
        Instant fresh = owner.day(outageFrom + 61);
        server.moveTo(fresh);
        state = owner.activation();
        assertThat(state.path("deliveryFault").asBoolean()).isFalse();
        assertThat(state.path("stage").asString()).isEqualTo(outageFrom == 0 ? "SCHEDULED" : "REPEATED");
        assertThat(server.channels().to(owner.phone).getLast()).satisfies(message -> {
            assertThat(message.accepted()).isTrue();
            assertThat(message.at()).isEqualTo(fresh);
        });
        Instant lastMoment = fresh.plus(ofDays(outageFrom == 0 ? 3 : 1)).plus(FINAL_WINDOW).minusSeconds(1);
        server.moveTo(lastMoment);
        assertThat(owner.activation().path("stage").asString()).isEqualTo("FINAL");
        owner.answerBySms();
        assertThat(owner.state()).isEqualTo("ACTIVE");
        assertThat(owner.reached("AWAITING_CONFIRMATION")).isEmpty();
        assertThat(owner.reached("RELEASED")).isEmpty();
        results.row("E10 outage from day " + outageFrom, design, held + " with deliveryFault for 60 days, " + failed
                + " failed attempts, " + warnings + " emails; sent again at " + owner.elapsed(fresh)
                + ", still answerable at " + owner.elapsed(lastMoment) + "; no release");
    }

    // Helpers

    private Instant clockNow() {
        return server.clock().now();
    }

    /**
     * A timer: released at the end of the final window, or a waiting period later for the control, although nobody
     * confirmed anything.
     */
    private void assertReleasedByTheTimerAlone(OwnerCase owner, int absenceDays) {
        boolean waits = owner.design == Design.WAITING_TIMER;
        Instant release = owner.start.plus(SILENCE).plus(waits ? WAITING : Duration.ZERO);
        server.moveTo(release.minusSeconds(1));
        assertThat(owner.state()).isEqualTo(waits ? "WAITING_PERIOD" : "CHECK_IN_PENDING");
        owner.assertNobodyCanRead();
        server.moveTo(owner.day(absenceDays));
        assertThat(owner.reached("RELEASED")).containsExactly(release);
        assertThat(owner.recipientReads()).isEqualTo(owner.text);
        assertThat(owner.storedConfirmations()).isZero();
        assertNobodyWasAsked(owner);
        owner.client().problem(409, "RELEASED", "POST", "/api/v1/activation/cancel", owner.reauth());
    }

    private void assertNobodyWasAsked(OwnerCase owner) {
        for (Holder holder : owner.trusted) {
            assertThat(server.channels().to(Long.toString(holder.telegramUserId()))).as("nobody was asked").isEmpty();
        }
    }

    /** From now on for this many days, with the owner silent again. */
    private void assertNeverReleased(OwnerCase owner, int days) {
        server.moveTo(clockNow().plus(ofDays(days)));
        assertThat(owner.reached("RELEASED")).isEmpty();
        owner.assertNobodyCanRead();
    }

    /** A confirmation signed with the person's real key and the right activation ID, while nobody was asked. */
    private void assertClaimRefused(OwnerCase owner, Holder holder) {
        String path = "/api/v1/mini/confirmations/" + owner.id;
        owner.mini(holder, "GET", path, null, 409, "NOT_AWAITING_CONFIRMATION");
        String body = TestPersons.confirmation(owner.id, holder.personId(),
                owner.activation().path("activationId").asString(), clockNow().toString(),
                List.of(new Confirmation.Item(owner.capsule.toString(), 1, owner.recipient.personId().toString(),
                        TestOwners.bytes(85))), holder.key());
        owner.mini(holder, "POST", path, body, 409, "NOT_AWAITING_CONFIRMATION");
    }

    /** The owner's browser computes the code itself from the key that the server sent. */
    private String codeInTheBrowser(OwnerClient owner) {
        return SafetyCodes.of(Base64.getDecoder().decode(person(owner).path("publicKey").asString()));
    }

    private static JsonNode person(OwnerClient owner) {
        for (JsonNode person : owner.expect(200, "GET", "/api/v1/persons", null)) {
            if (person.path("roles").get(0).asString().equals("TRUSTED_PERSON")) {
                return person;
            }
        }
        throw new AssertionError("no trusted person");
    }
}
