package kz.dlp.trust;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestHttp;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.crypto.SafetyCodes;
import kz.dlp.shared.crypto.TokenHashes;
import kz.dlp.shared.error.ProblemCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Trusted persons, recipients, invitations and key verification over real HTTP, against the contract (DIP-39). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class PersonsTests {

    private static final Pattern LINK = Pattern.compile(
            Pattern.quote("https://t.me/example_test_bot?start=inv_") + "([A-Za-z0-9_-]{43})");

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    OwnerClient owner;
    int nextPhone;

    @BeforeEach
    void newOwner() {
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
        nextPhone = 0;
    }

    @Test
    void anInvitationHasASingleUseBotLinkAndTheListShowsThePerson() {
        JsonNode created = owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"TRUSTED_PERSON\"],\"name\":\"  Aigerim  \",\"phone\":\"+77010000000\"}");
        String token = token(created);
        assertThat(created.path("smsSent").asBoolean()).as("this number never subscribed to the SMS emulator").isFalse();
        assertThat(Instant.parse(created.path("expiresAt").asString()))
                .isEqualTo(clock.now().plus(Duration.ofDays(14)));
        UUID personId = UUID.fromString(created.path("personId").asString());
        byte[] storedHash = jdbc.sql("select invitation_token_hash from person where id = ?").param(personId)
                .query(byte[].class).single();
        assertThat(storedHash).as("only the SHA-256 of the token is stored")
                .isEqualTo(TokenHashes.of(Base64.getUrlDecoder().decode(token)));

        JsonNode person = only(owner.expect(200, "GET", "/api/v1/persons", null));
        assertThat(person.path("id").asString()).isEqualTo(personId.toString());
        assertThat(person.path("name").asString()).isEqualTo("Aigerim");
        assertThat(person.path("phoneMasked").asString()).isEqualTo("+7 701 *** ** 00");
        assertThat(person.path("roles").toString()).isEqualTo("[\"TRUSTED_PERSON\"]");
        assertThat(person.path("invitation").asString()).isEqualTo("SENT");
        assertThat(person.path("keyStatus").asString()).isEqualTo("NONE");
        assertThat(person.has("publicKey")).isFalse();
        assertThat(person.toString()).doesNotContain("+77010000000");
    }

    @Test
    void onePhoneIsOnePersonWithBothRoles() {
        owner.expect(201, "POST", "/api/v1/persons", person("TRUSTED_PERSON\",\"RECIPIENT", "+77010000001"));
        owner.problem(409, "PERSON_EXISTS", "POST", "/api/v1/persons", person("RECIPIENT", "+77010000001"));
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("roles").toString())
                .isEqualTo("[\"TRUSTED_PERSON\",\"RECIPIENT\"]");
    }

    @Test
    void invalidPersonsAreRefused() {
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons", person("TRUSTED_PERSON", "+7701000000"));
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                "{\"roles\":[],\"name\":\"A\",\"phone\":\"+77010000000\"}");
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"   \",\"phone\":\"+77010000000\"}");
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                "{\"roles\":[\"RECIPIENT\"],\"name\":\"" + "a".repeat(81) + "\",\"phone\":\"+77010000000\"}");
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).isEmpty();
    }

    @Test
    void aNameWithControlCharactersIsRefused() {
        // The name goes into messages to the person: no control characters (Cc) and no bidirectional controls.
        UUID person = add("RECIPIENT");
        for (String name : List.of("a\\nb", "a\\tb", "ab\\n", "\\u0085ab", "a\\u007fb", "\\u202Eabc", "a\\u202Ab",
                "a\\u2066b", "a\\u2069b")) {
            JsonNode problem = owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                    "{\"roles\":[\"RECIPIENT\"],\"name\":\"" + name + "\",\"phone\":\"" + phone() + "\"}");
            assertThat(problem.path("detail").asString()).isEqualTo("Invalid value: name.");
            owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/persons/" + person,
                    "{\"name\":\"" + name + "\"}");
        }
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("name").asString())
                .isEqualTo("Person");
        // Letters of any alphabet, marks, punctuation and a zero-width joiner of an emoji stay allowed.
        owner.expect(200, "PATCH", "/api/v1/persons/" + person,
                "{\"name\":\"Әлия O’Neil-Ким \\uD83D\\uDC69\\u200D\\uD83D\\uDCBB\"}");
    }

    @Test
    void repeatedOrTooManyRolesAreRefused() {
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                person("RECIPIENT\",\"RECIPIENT", phone()));
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                person("RECIPIENT\",\"TRUSTED_PERSON\",\"RECIPIENT", phone()));
        UUID person = add("RECIPIENT");
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/persons/" + person,
                "{\"roles\":[\"TRUSTED_PERSON\",\"TRUSTED_PERSON\"]}");
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("roles").toString())
                .isEqualTo("[\"RECIPIENT\"]");
    }

    @Test
    void nullInRolesIsRefusedAndNotDropped() {
        String body = person("RECIPIENT", phone());
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons", body.replace("[\"RECIPIENT\"]", "[null]"));
        owner.problem(422, ProblemCodes.INVALID, "POST", "/api/v1/persons",
                body.replace("[\"RECIPIENT\"]", "[\"RECIPIENT\",null]"));
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).isEmpty();

        UUID person = add("RECIPIENT");
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/persons/" + person,
                "{\"roles\":[\"TRUSTED_PERSON\",null]}");
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("roles").toString())
                .isEqualTo("[\"RECIPIENT\"]");
    }

    @Test
    void fiveTrustedPersonsAndTwentyPersonsAtMost() {
        for (int i = 0; i < 5; i++) {
            add("TRUSTED_PERSON");
        }
        owner.problem(409, "LIMIT_REACHED", "POST", "/api/v1/persons", person("TRUSTED_PERSON", phone()));
        UUID recipient = add("RECIPIENT");
        owner.problem(409, "LIMIT_REACHED", "PATCH", "/api/v1/persons/" + recipient,
                "{\"roles\":[\"TRUSTED_PERSON\",\"RECIPIENT\"]}");
        for (int i = 0; i < 14; i++) {
            add("RECIPIENT");
        }
        owner.problem(409, "LIMIT_REACHED", "POST", "/api/v1/persons", person("RECIPIENT", phone()));
    }

    @Test
    void personsWhoDeclinedDoNotCountInTheLimitsNorInTheDefaultK() {
        List<UUID> trusted = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            trusted.add(add("TRUSTED_PERSON"));
        }
        TestOwners.decline(jdbc, trusted.get(0));
        add("TRUSTED_PERSON");
        owner.problem(409, "LIMIT_REACHED", "POST", "/api/v1/persons", person("TRUSTED_PERSON", phone()));
        TestOwners.decline(jdbc, trusted.get(1));
        UUID recipient = add("RECIPIENT");
        owner.expect(200, "PATCH", "/api/v1/persons/" + recipient, "{\"roles\":[\"TRUSTED_PERSON\"]}");
        for (int i = 0; i < 12; i++) {
            add("RECIPIENT");
        }
        // 19 entries, two of them declined: 17 of 20 places are taken.
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).hasSize(19);
        nextDay();
        add("RECIPIENT");
        add("RECIPIENT");
        add("RECIPIENT");
        owner.problem(409, "LIMIT_REACHED", "POST", "/api/v1/persons", person("RECIPIENT", phone()));

        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
        add("TRUSTED_PERSON");
        UUID second = add("TRUSTED_PERSON");
        TestOwners.decline(jdbc, second);
        assertThat(owner.expect(200, "GET", "/api/v1/activation/settings", null).path("k").asInt())
                .as("one trusted person is left").isEqualTo(1);
    }

    @Test
    void theListOfPersonsIsBoundedWithTheDeclinedOnes() {
        UUID ownerId = owner.owner().id();
        jdbc.sql("""
                insert into person (id, owner_id, trusted_person, recipient, invitation, invitation_expires_at,
                                    created_at)
                select gen_random_uuid(), ?, false, true, 'DECLINED', now(), now() from generate_series(1, 99)""")
                .param(ownerId).update();
        add("RECIPIENT");
        owner.problem(409, "LIMIT_REACHED", "POST", "/api/v1/persons", person("RECIPIENT", phone()));
        UUID declined = jdbc.sql("select id from person where owner_id = ? and name is null limit 1").param(ownerId)
                .query(UUID.class).single();
        owner.expect(204, "DELETE", "/api/v1/persons/" + declined, null);
        add("RECIPIENT");
    }

    @Test
    void twentyInvitationsInTwentyFourHours() {
        UUID first = add("RECIPIENT");
        for (int i = 0; i < 19; i++) {
            owner.expect(201, "POST", "/api/v1/persons/" + first + "/resend", null);
        }
        clock.tick(Duration.ofMinutes(10));
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
        HttpResponse<String> refused = owner.send("POST", "/api/v1/persons/" + first + "/resend", null);
        TestHttp.problem(refused, 429, ProblemCodes.RATE_LIMITED);
        assertThat(refused.headers().firstValue("Retry-After")).hasValue(Long.toString(Duration.ofHours(24)
                .minus(Duration.ofMinutes(10)).toSeconds()));
        owner.problem(429, ProblemCodes.RATE_LIMITED, "POST", "/api/v1/persons", person("RECIPIENT", phone()));
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).hasSize(1);

        clock.tick(Duration.ofHours(24));
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
        owner.expect(201, "POST", "/api/v1/persons/" + first + "/resend", null);
    }

    @Test
    void twoTabsCannotPassTheLimitTogether() throws Exception {
        for (int i = 0; i < 4; i++) {
            add("TRUSTED_PERSON");
        }
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String body = person("TRUSTED_PERSON", phone());
            requests.add(CompletableFuture.supplyAsync(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return owner.send("POST", "/api/v1/persons", body);
            }));
        }
        start.countDown();
        List<Integer> statuses = requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
        assertThat(statuses).containsOnlyOnce(201).filteredOn(status -> status != 201).containsOnly(409);
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).hasSize(5);
    }

    @Test
    void anInvitationExpiresAfterFourteenDaysAndResendGivesANewLink() {
        JsonNode created = owner.expect(201, "POST", "/api/v1/persons", person("RECIPIENT", phone()));
        UUID personId = UUID.fromString(created.path("personId").asString());
        clock.tick(Duration.ofDays(14));
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("invitation").asString())
                .isEqualTo("EXPIRED");

        JsonNode resent = owner.expect(201, "POST", "/api/v1/persons/" + personId + "/resend", null);
        assertThat(token(resent)).isNotEqualTo(token(created));
        byte[] storedHash = jdbc.sql("select invitation_token_hash from person where id = ?").param(personId)
                .query(byte[].class).single();
        assertThat(storedHash).as("the old link stops working")
                .isEqualTo(TokenHashes.of(Base64.getUrlDecoder().decode(token(resent))));
        assertThat(only(owner.expect(200, "GET", "/api/v1/persons", null)).path("invitation").asString())
                .isEqualTo("SENT");
    }

    @Test
    void acceptedAndDeclinedInvitationsAreNotResent() {
        UUID accepted = add("TRUSTED_PERSON");
        TestOwners.accept(jdbc, accepted, TestOwners.bytes(32), clock.now());
        owner.problem(409, "INVITATION_ACCEPTED", "POST", "/api/v1/persons/" + accepted + "/resend", null);
        UUID declined = add("RECIPIENT");
        TestOwners.decline(jdbc, declined);
        owner.problem(409, "INVITATION_CLOSED", "POST", "/api/v1/persons/" + declined + "/resend", null);
    }

    @Test
    void theOwnerVerifiesOnlyTheCurrentKey() {
        UUID personId = add("TRUSTED_PERSON");
        String path = "/api/v1/persons/" + personId + "/verify-key";
        byte[] key = TestOwners.bytes(32);
        owner.problem(409, "KEY_CHANGED", "POST", path, publicKey(key));

        TestOwners.accept(jdbc, personId, key, clock.now());
        JsonNode accepted = only(owner.expect(200, "GET", "/api/v1/persons", null));
        assertThat(accepted.path("invitation").asString()).isEqualTo("ACCEPTED");
        assertThat(accepted.path("keyStatus").asString()).isEqualTo("UNVERIFIED");
        assertThat(accepted.path("safetyCode").asString()).isEqualTo(SafetyCodes.of(key));
        owner.problem(409, "KEY_CHANGED", "POST", path, publicKey(TestOwners.bytes(32)));
        owner.problem(422, ProblemCodes.INVALID, "POST", path, publicKey(TestOwners.bytes(31)));
        owner.expect(204, "POST", path, publicKey(key));
        assertThat(keyStatus()).isEqualTo("VERIFIED");

        byte[] newKey = TestOwners.bytes(32);
        TestOwners.changeKey(jdbc, personId, newKey);
        assertThat(keyStatus()).as("any key change resets the status (FR-CRY-17)").isEqualTo("UNVERIFIED");
        owner.problem(409, "KEY_CHANGED", "POST", path, publicKey(key));
        owner.expect(204, "POST", path, publicKey(newKey));
        assertThat(keyStatus()).isEqualTo("VERIFIED");

        TestOwners.loseKey(jdbc, personId);
        JsonNode lost = only(owner.expect(200, "GET", "/api/v1/persons", null));
        assertThat(lost.path("keyStatus").asString()).isEqualTo("LOST");
        assertThat(lost.has("publicKey")).isFalse();
        owner.problem(409, "KEY_CHANGED", "POST", path, publicKey(newKey));
    }

    @Test
    void renameAndChangeRoles() {
        UUID personId = add("TRUSTED_PERSON");
        JsonNode renamed = owner.expect(200, "PATCH", "/api/v1/persons/" + personId, "{\"name\":\" Dana \"}");
        assertThat(renamed.path("name").asString()).isEqualTo("Dana");
        assertThat(renamed.path("roles").toString()).isEqualTo("[\"TRUSTED_PERSON\"]");
        JsonNode both = owner.expect(200, "PATCH", "/api/v1/persons/" + personId,
                "{\"roles\":[\"RECIPIENT\",\"TRUSTED_PERSON\"]}");
        assertThat(both.path("roles").toString()).isEqualTo("[\"TRUSTED_PERSON\",\"RECIPIENT\"]");
        owner.problem(422, ProblemCodes.INVALID, "PATCH", "/api/v1/persons/" + personId, "{\"roles\":[]}");
        owner.expect(204, "DELETE", "/api/v1/persons/" + personId, null);
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).isEmpty();
    }

    @Test
    void anotherOwnersPersonIsNotFound() {
        UUID personId = add("TRUSTED_PERSON");
        OwnerClient other = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
        String path = "/api/v1/persons/" + personId;
        other.problem(404, ProblemCodes.NOT_FOUND, "PATCH", path, "{\"name\":\"X\"}");
        other.problem(404, ProblemCodes.NOT_FOUND, "DELETE", path, null);
        other.problem(404, ProblemCodes.NOT_FOUND, "POST", path + "/resend", null);
        other.problem(404, ProblemCodes.NOT_FOUND, "POST", path + "/verify-key", publicKey(TestOwners.bytes(32)));
        assertThat(other.expect(200, "GET", "/api/v1/persons", null)).isEmpty();
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).hasSize(1);
    }

    @Test
    void personsNeedASessionAndChangesItsCsrfToken() {
        String url = "http://127.0.0.1:" + port + "/api/v1/persons";
        TestHttp.problem(TestHttp.send("GET", url, null), 401, ProblemCodes.UNAUTHENTICATED);
        TestOwners.Owner session = owner.owner();
        TestHttp.problem(TestHttp.send("POST", url, person("RECIPIENT", phone()),
                "Cookie", "DL_SESSION=" + session.session() + "; DL_CSRF=" + session.csrf()), 403, ProblemCodes.CSRF);
        assertThat(owner.expect(200, "GET", "/api/v1/persons", null)).isEmpty();
    }

    private void nextDay() {
        clock.tick(Duration.ofHours(24));
        owner = new OwnerClient(port, TestOwners.login(jdbc, owner.owner().id(), clock.now()));
    }

    private UUID add(String role) {
        return UUID.fromString(owner.expect(201, "POST", "/api/v1/persons", person(role, phone()))
                .path("personId").asString());
    }

    private String keyStatus() {
        return only(owner.expect(200, "GET", "/api/v1/persons", null)).path("keyStatus").asString();
    }

    private String phone() {
        return String.format("+7701%07d", nextPhone++);
    }

    private static String person(String roles, String phone) {
        return "{\"roles\":[\"" + roles + "\"],\"name\":\"Person\",\"phone\":\"" + phone + "\"}";
    }

    private static String publicKey(byte[] key) {
        return "{\"publicKey\":\"" + Base64.getEncoder().encodeToString(key) + "\"}";
    }

    private static String token(JsonNode invitation) {
        Matcher link = LINK.matcher(invitation.path("botLink").asString());
        assertThat(link.matches()).as(invitation.path("botLink").asString()).isTrue();
        return link.group(1);
    }

    private static JsonNode only(JsonNode array) {
        assertThat(array).hasSize(1);
        return array.get(0);
    }
}
