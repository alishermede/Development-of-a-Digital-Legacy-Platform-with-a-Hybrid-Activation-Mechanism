package kz.dlp.auth;

import static kz.dlp.TestHttp.assertMatchesContract;
import static kz.dlp.TestHttp.json;
import static kz.dlp.TestHttp.problem;
import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request.Method;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.dlp.TestHttp;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.error.ProblemCodes;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.util.RawValue;

/**
 * Registration, login, sessions, password change, recovery and account deletion over real HTTP, against the contract
 * (DIP-38). The security clock stands still until a test moves it; emails are recorded instead of sent. Every account
 * comes from its own client address (X-Forwarded-For), so the rate limits of one test never touch another.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, AuthTests.Config.class})
class AuthTests {

    static final String ORIGIN = "http://127.0.0.1:8088";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final AtomicInteger NEXT = new AtomicInteger();
    private static final Pattern LINK = Pattern.compile(Pattern.quote(ORIGIN) + "/#confirm-email=([A-Za-z0-9_-]{43})");

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        MutableSecurityClock testSecurityClock() {
            return new MutableSecurityClock(Instant.parse("2026-12-24T09:00:00Z"));
        }

        @Bean
        @Primary
        RecordingEmailSender recordingEmailSender() {
            return new RecordingEmailSender();
        }
    }

    /** Records emails when the transaction commits, as the real sender hands them over. */
    static final class RecordingEmailSender implements EmailSender {

        final List<EmailMessage> sent = new CopyOnWriteArrayList<>();

        @Override
        public void sendAfterCommit(EmailMessage message) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sent.add(message);
                    }
                });
            } else {
                sent.add(message);
            }
        }

        @Override
        public DeliveryResult sendNow(EmailMessage message) {
            sent.add(message);
            return DeliveryResult.accepted(null);
        }

        List<EmailMessage> to(String email) {
            return sent.stream().filter(message -> message.to().equals(email)).toList();
        }
    }

    /** What the browser of one person knows; the email is stored with a lower-case domain. */
    record Account(String email, UUID ownerId, byte[] authKey, byte[] recoveryAuthKey, byte[] salt, String client) {

        String stored() {
            return email.substring(0, email.indexOf('@')) + email.substring(email.indexOf('@')).toLowerCase();
        }
    }

    /** The two cookies of a session. */
    record Session(String token, String csrf) {

        String[] headers() {
            return new String[] {"Cookie", "DL_SESSION=" + token + "; DL_CSRF=" + csrf, "X-DL-CSRF", csrf};
        }

        String[] withoutCsrf() {
            return new String[] {"Cookie", "DL_SESSION=" + token + "; DL_CSRF=" + csrf};
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    RecordingEmailSender emails;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Logins logins;

    // Registration and confirmation

    @Test
    void registrationBecomesAnAccountOnlyAfterTheLink() {
        Account account = newAccount();
        HttpResponse<String> registered = post("/api/v1/auth/register", registerBody(account, account.ownerId()),
                account);
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        assertThat(registered.body()).isEmpty();
        assertMatchesContract(Method.POST, "/api/v1/auth/register", registered);

        problem(login(account, account.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        List<EmailMessage> sent = emails.to(account.stored());
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().subject()).contains("подтвердите");
        String token = linkToken(sent.getFirst());

        HttpResponse<String> confirmed = post("/api/v1/auth/confirm-email", tokenBody(token), account);
        assertThat(confirmed.statusCode()).as(confirmed.body()).isEqualTo(204);
        assertMatchesContract(Method.POST, "/api/v1/auth/confirm-email", confirmed);
        HttpResponse<String> again = post("/api/v1/auth/confirm-email", tokenBody(token), account);
        problem(again, 410, ProblemCodes.GONE);
        assertMatchesContract(Method.POST, "/api/v1/auth/confirm-email", again);

        HttpResponse<String> loggedIn = login(account, account.authKey());
        assertThat(loggedIn.statusCode()).as(loggedIn.body()).isEqualTo(200);
        assertMatchesContract(Method.POST, "/api/v1/auth/login", loggedIn);
        JsonNode body = json(loggedIn);
        assertThat(body.path("ownerId").asString()).isEqualTo(account.ownerId().toString());
        assertThat(body.path("email").asString()).isEqualTo(account.stored());
        assertThat(body.path("kdf").path("salt").asString()).isEqualTo(b64(account.salt()));
        assertThat(body.path("language").asString()).isEqualTo("ru");
        assertThat(body.path("totpEnabled").asBoolean()).isFalse();
    }

    @Test
    void aNewLinkReplacesTheOldOne() {
        Account account = newAccount();
        post("/api/v1/auth/register", registerBody(account, account.ownerId()), account);
        String first = linkToken(emails.to(account.stored()).getLast());

        HttpResponse<String> resent = post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), account);
        assertThat(resent.statusCode()).isEqualTo(204);
        assertMatchesContract(Method.POST, "/api/v1/auth/confirm-email/resend", resent);
        String second = linkToken(emails.to(account.stored()).getLast());

        problem(post("/api/v1/auth/confirm-email", tokenBody(first), account), 410, ProblemCodes.GONE);
        assertThat(post("/api/v1/auth/confirm-email", tokenBody(second), account).statusCode()).isEqualTo(204);
    }

    @Test
    void aLinkExpiresAfter24HoursAndResendDoesNotExtendIt() {
        Account account = newAccount();
        post("/api/v1/auth/register", registerBody(account, account.ownerId()), account);
        clock.tick(Duration.ofHours(23));
        post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), account);
        String token = linkToken(emails.to(account.stored()).getLast());
        clock.tick(Duration.ofHours(1));

        problem(post("/api/v1/auth/confirm-email", tokenBody(token), account), 410, ProblemCodes.GONE);
        int before = emails.to(account.stored()).size();
        post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), account);
        assertThat(emails.to(account.stored())).hasSize(before);
    }

    @Test
    void registeringAnAddressWithAnAccountChangesNothingAndTellsTheOwner() {
        Account account = registered();
        Account other = new Account(account.email(), UUID.randomUUID(), random(32), random(32), random(16),
                newClient());

        HttpResponse<String> response = post("/api/v1/auth/register", registerBody(other, other.ownerId()), other);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.body()).isEmpty();
        EmailMessage attempt = emails.to(account.stored()).getLast();
        assertThat(attempt.subject()).contains("попытка");
        assertThat(LINK.matcher(attempt.text()).find()).isFalse();
        assertThat(jdbc.sql("select count(*) from pending_registration where email = ?").param(account.stored())
                .query(Long.class).single()).isZero();
        assertThat(login(account, account.authKey()).statusCode()).isEqualTo(200);
        problem(login(other, other.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
    }

    @Test
    void anOwnerIdGoesToTheFirstAddressThatConfirms() {
        Account first = newAccount();
        Account second = new Account(newEmail(), first.ownerId(), random(32), random(32), random(16), newClient());
        post("/api/v1/auth/register", registerBody(first, first.ownerId()), first);
        post("/api/v1/auth/register", registerBody(second, second.ownerId()), second);

        assertThat(post("/api/v1/auth/confirm-email", tokenBody(linkToken(emails.to(first.stored()).getLast())), first)
                .statusCode()).isEqualTo(204);
        problem(post("/api/v1/auth/confirm-email", tokenBody(linkToken(emails.to(second.stored()).getLast())), second),
                410, ProblemCodes.GONE);
        assertThat(jdbc.sql("select count(*) from pending_registration where email = ?").param(second.stored())
                .query(Long.class).single()).isZero();
    }

    @Test
    void valuesTheSchemaCannotCheckAreInvalid() {
        Account account = newAccount();
        ObjectNode notV4 = registerBody(account, UUID.fromString("3d6f0a51-7c2e-1b8a-9f13-5e7d2c4b1a90"));
        problem(post("/api/v1/auth/register", notV4, account), 422, ProblemCodes.INVALID);
        ObjectNode shortKey = registerBody(account, account.ownerId()).put("publicKey", b64(random(31)));
        problem(post("/api/v1/auth/register", shortKey, account), 422, ProblemCodes.INVALID);
        ObjectNode zone = registerBody(account, account.ownerId()).put("timeZone", "Mars/Olympus");
        problem(post("/api/v1/auth/register", zone, account), 422, ProblemCodes.INVALID);
        ObjectNode salt = registerBody(account, account.ownerId());
        ((ObjectNode) salt.get("kdf")).put("salt", b64(random(15)));
        problem(post("/api/v1/auth/register", salt, account), 422, ProblemCodes.INVALID);
        ObjectNode cyrillic = registerBody(account, account.ownerId()).put("email", "владелец@example.kz");
        problem(post("/api/v1/auth/register", cyrillic, account), 422, ProblemCodes.INVALID);
        assertThat(emails.to(account.stored())).isEmpty();
    }

    // Strict JSON (contract, "Conventions")

    @Test
    void valuesOfAWrongJsonTypeAreInvalid() {
        Account account = newAccount();
        for (String opsLimit : List.of("\"3\"", "3.5", "true")) {
            ObjectNode body = registerBody(account, account.ownerId());
            ((ObjectNode) body.get("kdf")).putRawValue("opsLimit", new RawValue(opsLimit));
            problem(post("/api/v1/auth/register", body, account), 422, ProblemCodes.INVALID);
        }
        problem(post("/api/v1/auth/register", registerBody(account, account.ownerId()).put("email", 5), account),
                422, ProblemCodes.INVALID);
        problem(post("/api/v1/auth/register", registerBody(account, account.ownerId()).put("language", 5), account),
                422, ProblemCodes.INVALID);
        problem(post("/api/v1/auth/register", registerBody(account, account.ownerId())
                .putRawValue("authKey", new RawValue("[1, 2, 3]")), account), 422, ProblemCodes.INVALID);
        assertThat(emails.to(account.stored())).isEmpty();

        Account registered = registered();
        problem(post("/api/v1/auth/confirm-email", JSON.createObjectNode().put("token", 5), registered),
                422, ProblemCodes.INVALID);
        problem(post("/api/v1/auth/login", loginBody(registered, registered.authKey()).put("email", 5), registered),
                422, ProblemCodes.INVALID);
        problem(post("/api/v1/auth/login", loginBody(registered, registered.authKey()).put("authKey", 5), registered),
                422, ProblemCodes.INVALID);
    }

    @Test
    void aStringWithNulIsInvalid() {
        Account account = newAccount();
        problem(post("/api/v1/auth/register", registerBody(account, account.ownerId())
                .put("timeZone", "Asia/Almaty\u0000"), account), 422, ProblemCodes.INVALID);
        problem(post("/api/v1/auth/register", registerBody(account, account.ownerId())
                .put("email", "a\u0000" + account.email()), account), 422, ProblemCodes.INVALID);
        assertThat(emails.to(account.stored())).isEmpty();
        problem(post("/api/v1/auth/confirm-email", tokenBody("a\u0000b"), account), 422, ProblemCodes.INVALID);
        problem(post("/api/v1/auth/prelogin", emailBody("a\u0000b@example.kz"), account), 422, ProblemCodes.INVALID);
    }

    // Paths and methods outside the contract, with a session (contract, "Conventions")

    @Test
    void withASessionAnUnknownPathOrMethodIsNotFound() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));

        problem(TestHttp.send("GET", url("/api/v1/not-in-contract"), null, session.withoutCsrf()),
                404, ProblemCodes.NOT_FOUND);
        problem(TestHttp.send("POST", url("/api/v1/not-in-contract"), "{}", session.headers()),
                404, ProblemCodes.NOT_FOUND);
        problem(TestHttp.send("DELETE", url("/api/v1/auth/session"), null, session.headers()),
                404, ProblemCodes.NOT_FOUND);
        problem(TestHttp.send("GET", url("/api/v1/auth/password"), null, session.withoutCsrf()),
                404, ProblemCodes.NOT_FOUND);
        problem(TestHttp.send("OPTIONS", url("/api/v1/not-in-contract"), null, session.withoutCsrf()),
                404, ProblemCodes.NOT_FOUND);
        HttpResponse<String> head = TestHttp.send("HEAD", url("/api/v1/auth/login"), null, session.withoutCsrf());
        assertThat(head.statusCode()).isEqualTo(404);
        assertThat(head.body()).isEmpty();
        // An operation that exists but no rule lists is still refused (deny by default).
        problem(TestHttp.send("GET", url("/error"), null, session.withoutCsrf()), 403, ProblemCodes.FORBIDDEN);
        // The session still works.
        assertThat(getSession(session).statusCode()).isEqualTo(200);
    }

    @Test
    void headAndOptionsNeedTheSessionOfThePath() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));

        HttpResponse<String> head = TestHttp.send("HEAD", url("/api/v1/auth/session"), null, session.withoutCsrf());
        assertThat(head.statusCode()).isEqualTo(200);
        assertThat(head.body()).isEmpty();
        assertThat(TestHttp.send("HEAD", url("/api/v1/auth/session"), null).statusCode()).isEqualTo(401);

        HttpResponse<String> options = TestHttp.send("OPTIONS", url("/api/v1/auth/session"), null,
                session.withoutCsrf());
        assertThat(options.statusCode()).isEqualTo(200);
        assertThat(options.headers().firstValue("Allow")).hasValueSatisfying(
                allow -> assertThat(allow).contains("GET").doesNotContain("POST"));
        problem(TestHttp.send("OPTIONS", url("/api/v1/auth/session"), null), 401, ProblemCodes.UNAUTHENTICATED);
        problem(TestHttp.send("OPTIONS", url("/api/v1/auth/password"), null), 401, ProblemCodes.UNAUTHENTICATED);
        assertThat(TestHttp.send("OPTIONS", url("/api/v1/auth/password"), null, session.withoutCsrf()).statusCode())
                .isEqualTo(200);
    }

    // Answers for addresses without an account (NFR-SEC-13)

    @Test
    void preloginAnswersTheSameWayForAnyAddress() {
        Account account = registered();
        int at = account.email().indexOf('@');
        String typed = "  " + account.email().substring(0, at) + account.email().substring(at).toUpperCase() + " ";
        HttpResponse<String> known = post("/api/v1/auth/prelogin", emailBody(typed), account);
        assertMatchesContract(Method.POST, "/api/v1/auth/prelogin", known);
        assertThat(json(known).path("salt").asString()).as("the domain is not case-sensitive")
                .isEqualTo(b64(account.salt()));
        String otherCase = account.email().substring(0, at).toLowerCase() + account.email().substring(at);
        assertThat(json(post("/api/v1/auth/prelogin", emailBody(otherCase), account)).path("salt").asString())
                .as("the part before @ is").isNotEqualTo(b64(account.salt()));

        String unknown = newEmail();
        HttpResponse<String> first = post("/api/v1/auth/prelogin", emailBody(unknown), account);
        assertThat(first.statusCode()).isEqualTo(200);
        assertMatchesContract(Method.POST, "/api/v1/auth/prelogin", first);
        JsonNode fake = json(first);
        assertThat(fake.path("opsLimit").asInt()).isEqualTo(Kdf.DEFAULT_OPS_LIMIT);
        assertThat(fake.path("memLimitBytes").asInt()).isEqualTo(Kdf.DEFAULT_MEM_LIMIT_BYTES);
        assertThat(Base64.getDecoder().decode(fake.path("salt").asString())).hasSize(16);
        assertThat(json(post("/api/v1/auth/prelogin", emailBody(unknown), account))).isEqualTo(fake);
        assertThat(json(post("/api/v1/auth/prelogin", emailBody(newEmail()), account)).path("salt"))
                .isNotEqualTo(fake.path("salt"));
    }

    @Test
    void recoveryStartAnswersTheSameWayForAnyAddress() {
        Account account = registered();
        HttpResponse<String> known = post("/api/v1/auth/recovery/start", emailBody(account.email()), account);
        assertMatchesContract(Method.POST, "/api/v1/auth/recovery/start", known);
        assertThat(json(known).path("ownerId").asString()).isEqualTo(account.ownerId().toString());
        byte[] real = Base64.getDecoder().decode(json(known).path("encryptedAccountKeyByRecoveryKey").asString());

        String unknown = newEmail();
        HttpResponse<String> response = post("/api/v1/auth/recovery/start", emailBody(unknown), account);
        assertMatchesContract(Method.POST, "/api/v1/auth/recovery/start", response);
        JsonNode fake = json(response);
        UUID ownerId = UUID.fromString(fake.path("ownerId").asString());
        assertThat(ownerId.version()).isEqualTo(4);
        assertThat(ownerId.variant()).isEqualTo(2);
        byte[] wrapped = Base64.getDecoder().decode(fake.path("encryptedAccountKeyByRecoveryKey").asString());
        assertThat(wrapped).hasSize(real.length).hasSize(FakeAnswers.WRAPPED_KEY_BYTES);
        assertThat(wrapped[0]).isEqualTo((byte) 1);
        assertThat(json(post("/api/v1/auth/recovery/start", emailBody(unknown), account))).isEqualTo(fake);
    }

    @Test
    void resendAndLoginAnswerTheSameWayForAnyAddress() {
        Account account = registered();
        Account unknown = newAccount();
        int before = emails.sent.size();

        assertThat(post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), account).statusCode())
                .isEqualTo(204);
        assertThat(post("/api/v1/auth/confirm-email/resend", emailBody(unknown.email()), unknown).statusCode())
                .isEqualTo(204);
        assertThat(emails.sent).hasSize(before);

        problem(login(account, random(32)), 401, ProblemCodes.UNAUTHENTICATED);
        HttpResponse<String> missing = login(unknown, unknown.authKey());
        problem(missing, 401, ProblemCodes.UNAUTHENTICATED);
        assertMatchesContract(Method.POST, "/api/v1/auth/login", missing);
    }

    // Sessions, CSRF and Origin

    @Test
    void loginSetsTheTwoCookiesOfTheContract() {
        Account account = registered();
        HttpResponse<String> response = login(account, account.authKey());

        List<String> cookies = response.headers().allValues("Set-Cookie");
        assertThat(cookies).hasSize(2);
        String session = cookie(cookies, "DL_SESSION");
        String csrf = cookie(cookies, "DL_CSRF");
        assertThat(session).matches("DL_SESSION=[A-Za-z0-9_-]{43}; Path=/api/v1; Secure; HttpOnly; SameSite=Strict");
        assertThat(csrf).matches("DL_CSRF=[A-Za-z0-9_-]{43}; Path=/; Secure; SameSite=Strict");
    }

    @Test
    void aLoginCheckedBeforeARecoveryCreatesNoSession() {
        Account account = registered();
        // Between this login's key check and its session, a recovery replaces the key and ends every session.
        logins.afterKeyCheck(() -> {
            jdbc.sql("update owner set auth_key_hash = 'replaced-by-recovery' where id = ?").param(account.ownerId())
                    .update();
            jdbc.sql("delete from owner_session where owner_id = ?").param(account.ownerId()).update();
        });
        try {
            TestHttp.problem(login(account, account.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        } finally {
            logins.afterKeyCheck(() -> {
            });
        }
        assertThat(jdbc.sql("select count(*) from owner_session where owner_id = ?").param(account.ownerId())
                .query(Integer.class).single()).as("no session with the replaced key").isZero();
    }

    @Test
    void theSessionAndLogout() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));

        HttpResponse<String> current = TestHttp.send("GET", url("/api/v1/auth/session"), null,
                session.withoutCsrf());
        assertThat(current.statusCode()).isEqualTo(200);
        assertMatchesContract(Method.GET, "/api/v1/auth/session", current);
        assertThat(json(current).path("ownerId").asString()).isEqualTo(account.ownerId().toString());

        problem(TestHttp.send("POST", url("/api/v1/auth/logout"), null, session.withoutCsrf()), 403,
                ProblemCodes.CSRF);
        HttpResponse<String> out = TestHttp.send("POST", url("/api/v1/auth/logout"), null, session.headers());
        assertThat(out.statusCode()).isEqualTo(204);
        assertMatchesContract(Method.POST, "/api/v1/auth/logout", out);
        assertThat(out.headers().allValues("Set-Cookie")).anySatisfy(c -> assertThat(c).startsWith("DL_SESSION=;")
                .contains("Max-Age=0")).anySatisfy(c -> assertThat(c).startsWith("DL_CSRF=;").contains("Max-Age=0"));

        problem(TestHttp.send("GET", url("/api/v1/auth/session"), null, session.withoutCsrf()), 401,
                ProblemCodes.UNAUTHENTICATED);
        assertThat(TestHttp.send("POST", url("/api/v1/auth/logout"), null, session.headers()).statusCode())
                .as("logout without a valid session still clears the cookies").isEqualTo(204);
    }

    @Test
    void aSessionEndsAfter30MinutesWithoutARequest() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));

        clock.tick(Duration.ofMinutes(29));
        assertThat(getSession(session).statusCode()).isEqualTo(200);
        clock.tick(Duration.ofMinutes(29));
        assertThat(getSession(session).statusCode()).as("the request 29 minutes ago extended it").isEqualTo(200);
        clock.tick(Duration.ofMinutes(30));
        problem(getSession(session), 401, ProblemCodes.UNAUTHENTICATED);
    }

    @Test
    void aSessionEndsAt12HoursAfterLoginEvenWhenUsed() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));

        for (int request = 1; request <= 24; request++) {
            clock.tick(Duration.ofMinutes(29));
            assertThat(getSession(session).statusCode()).as("after %d minutes", request * 29).isEqualTo(200);
        }
        clock.tick(Duration.ofMinutes(29));
        problem(getSession(session), 401, ProblemCodes.UNAUTHENTICATED);
    }

    @Test
    void requestsWithoutASessionNeedTheOriginOfTheWebApplication() {
        Account account = registered();
        String body = loginBody(account, account.authKey()).toString();

        problem(TestHttp.send("POST", url("/api/v1/auth/login"), body, "X-Forwarded-For", account.client()), 403,
                ProblemCodes.FORBIDDEN);
        problem(TestHttp.send("POST", url("/api/v1/auth/login"), body, "Origin", "https://evil.example",
                "X-Forwarded-For", account.client()), 403, ProblemCodes.FORBIDDEN);
        problem(TestHttp.send("POST", url("/api/v1/auth/register"), "{}", "Origin", "null",
                "X-Forwarded-For", account.client()), 403, ProblemCodes.FORBIDDEN);
        // The check uses the decoded path: an encoded letter reaches login and is checked as login.
        problem(TestHttp.send("POST", url("/api/v1/auth/%6Cogin"), body, "X-Forwarded-For", account.client()), 403,
                ProblemCodes.FORBIDDEN);
        for (String spelling : List.of("/api/v1/auth/LOGIN", "/api/v1/auth/login/")) {
            assertThat(TestHttp.send("POST", url(spelling), body, "X-Forwarded-For", account.client()).statusCode())
                    .as("%s without Origin", spelling).isNotEqualTo(200);
        }
        HttpResponse<String> stale = TestHttp.send("POST", url("/api/v1/auth/login"), body, "Origin", ORIGIN,
                "X-Forwarded-For", account.client(), "Cookie", "DL_SESSION=" + Tokens.issue().value());
        assertThat(stale.statusCode()).as("a stale session cookie does not stop a login").isEqualTo(200);
    }

    @Test
    void changesWithASessionNeedItsCsrfToken() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));
        Session other = session(login(account, account.authKey()));
        String body = passwordBody(account.authKey(), random(32), random(16)).toString();

        problem(TestHttp.send("PUT", url("/api/v1/auth/password"), body, session.withoutCsrf()), 403,
                ProblemCodes.CSRF);
        problem(TestHttp.send("PUT", url("/api/v1/auth/password"), body, "Cookie", "DL_SESSION=" + session.token(),
                "X-DL-CSRF", other.csrf()), 403, ProblemCodes.CSRF);
        problem(TestHttp.send("DELETE", url("/api/v1/account"), reauthBody(account.authKey()).toString(),
                "Cookie", "DL_SESSION=" + session.token(), "X-DL-CSRF", "x"), 403, ProblemCodes.CSRF);
        assertThat(login(account, account.authKey()).statusCode()).as("nothing was changed").isEqualTo(200);
    }

    // Rate limits (NFR-SEC-05)

    @Test
    void tenFailedLoginsBlockTheAccountForTheRestOfTheMinute() {
        Account account = registered();
        for (int attempt = 0; attempt < 10; attempt++) {
            Account elsewhere = new Account(account.email(), account.ownerId(), account.authKey(),
                    account.recoveryAuthKey(), account.salt(), newClient());
            problem(login(elsewhere, random(32)), 401, ProblemCodes.UNAUTHENTICATED);
        }
        HttpResponse<String> blocked = login(account, account.authKey());
        problem(blocked, 429, ProblemCodes.RATE_LIMITED);
        assertMatchesContract(Method.POST, "/api/v1/auth/login", blocked);
        assertThat(Integer.parseInt(blocked.headers().firstValue("Retry-After").orElseThrow())).isBetween(1, 60);

        clock.tick(Duration.ofSeconds(61));
        assertThat(login(account, account.authKey()).statusCode()).isEqualTo(200);
    }

    @Test
    void tenFailedLoginsBlockTheClientButCorrectLoginsDoNotCount() {
        Account account = registered();
        for (int attempt = 0; attempt < 15; attempt++) {
            assertThat(login(account, account.authKey()).statusCode()).isEqualTo(200);
        }
        for (int attempt = 0; attempt < 10; attempt++) {
            Account guess = new Account(newEmail(), UUID.randomUUID(), random(32), random(32), random(16),
                    account.client());
            problem(login(guess, guess.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        }
        problem(login(account, account.authKey()), 429, ProblemCodes.RATE_LIMITED);
    }

    @Test
    void tenWrongCurrentKeysBlockThePasswordChangeAndTheDeletion() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));
        for (int attempt = 0; attempt < 10; attempt++) {
            problem(TestHttp.send("DELETE", url("/api/v1/account"), reauthBody(random(32)).toString(),
                    session.headers()), 401, ProblemCodes.UNAUTHENTICATED);
        }
        HttpResponse<String> deletion = TestHttp.send("DELETE", url("/api/v1/account"),
                reauthBody(account.authKey()).toString(), session.headers());
        problem(deletion, 429, ProblemCodes.RATE_LIMITED);
        assertMatchesContract(Method.DELETE, "/api/v1/account", deletion);
        HttpResponse<String> change = TestHttp.send("PUT", url("/api/v1/auth/password"),
                passwordBody(account.authKey(), random(32), random(16)).toString(), session.headers());
        problem(change, 429, ProblemCodes.RATE_LIMITED);
        assertMatchesContract(Method.PUT, "/api/v1/auth/password", change);
    }

    @Test
    void registrationEmailsAreLimitedPerAddress() {
        Account account = newAccount();
        post("/api/v1/auth/register", registerBody(account, account.ownerId()), account);
        post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), account);
        post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), account);
        Account elsewhere = new Account(account.email(), account.ownerId(), account.authKey(),
                account.recoveryAuthKey(), account.salt(), newClient());

        problem(post("/api/v1/auth/confirm-email/resend", emailBody(account.email()), elsewhere), 429,
                ProblemCodes.RATE_LIMITED);
        assertThat(emails.to(account.stored())).hasSize(3);
    }

    @Test
    void theForwardedAddressWrittenByTheClientIsNotUsed() {
        Account account = registered();
        String forged = "192.0.2.1";
        for (int attempt = 0; attempt < 10; attempt++) {
            Account guess = new Account(newEmail(), UUID.randomUUID(), random(32), random(32), random(16),
                    forged + ", " + account.client());
            problem(login(guess, guess.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        }
        Account sameClient = new Account(account.email(), account.ownerId(), account.authKey(),
                account.recoveryAuthKey(), account.salt(), "192.0.2.2, " + account.client());
        problem(login(sameClient, account.authKey()), 429, ProblemCodes.RATE_LIMITED);
    }

    // Password change, recovery, deletion

    @Test
    void passwordChangeEndsOtherSessionsAndReplacesTheCsrfToken() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));
        Session other = session(login(account, account.authKey()));
        byte[] newKey = random(32);
        byte[] newSalt = random(16);

        HttpResponse<String> wrong = TestHttp.send("PUT", url("/api/v1/auth/password"),
                passwordBody(random(32), newKey, newSalt).toString(), session.headers());
        problem(wrong, 401, ProblemCodes.UNAUTHENTICATED);
        HttpResponse<String> changed = TestHttp.send("PUT", url("/api/v1/auth/password"),
                passwordBody(account.authKey(), newKey, newSalt).toString(), session.headers());
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(204);
        assertMatchesContract(Method.PUT, "/api/v1/auth/password", changed);
        String csrf = cookie(changed.headers().allValues("Set-Cookie"), "DL_CSRF");
        Session renewed = new Session(session.token(), csrf.substring("DL_CSRF=".length(), csrf.indexOf(';')));

        problem(getSession(other), 401, ProblemCodes.UNAUTHENTICATED);
        problem(TestHttp.send("POST", url("/api/v1/auth/logout"), null, session.headers()), 403, ProblemCodes.CSRF);
        assertThat(json(getSession(renewed)).path("kdf").path("salt").asString()).isEqualTo(b64(newSalt));
        problem(login(account, account.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        assertThat(login(account, newKey).statusCode()).isEqualTo(200);
        assertThat(TestHttp.send("POST", url("/api/v1/auth/logout"), null, renewed.headers()).statusCode())
                .isEqualTo(204);
    }

    @Test
    void recoverySetsANewPasswordAndEndsEverySession() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));
        byte[] newKey = random(32);

        HttpResponse<String> wrong = post("/api/v1/auth/recovery/complete",
                recoveryBody(account.email(), random(32), newKey), account);
        problem(wrong, 401, ProblemCodes.UNAUTHENTICATED);
        assertMatchesContract(Method.POST, "/api/v1/auth/recovery/complete", wrong);
        problem(post("/api/v1/auth/recovery/complete", recoveryBody(newEmail(), account.recoveryAuthKey(), newKey),
                account), 401, ProblemCodes.UNAUTHENTICATED);

        HttpResponse<String> recovered = post("/api/v1/auth/recovery/complete",
                recoveryBody(account.email(), account.recoveryAuthKey(), newKey), account);
        assertThat(recovered.statusCode()).as(recovered.body()).isEqualTo(204);
        assertMatchesContract(Method.POST, "/api/v1/auth/recovery/complete", recovered);
        problem(getSession(session), 401, ProblemCodes.UNAUTHENTICATED);
        problem(login(account, account.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        assertThat(login(account, newKey).statusCode()).isEqualTo(200);
    }

    @Test
    void deletingTheAccountNeedsTheKeyAndRemovesEverything() {
        Account account = registered();
        Session session = session(login(account, account.authKey()));

        problem(TestHttp.send("DELETE", url("/api/v1/account"), reauthBody(random(32)).toString(), session.headers()),
                401, ProblemCodes.UNAUTHENTICATED);
        HttpResponse<String> deleted = TestHttp.send("DELETE", url("/api/v1/account"),
                reauthBody(account.authKey()).toString(), session.headers());
        assertThat(deleted.statusCode()).as(deleted.body()).isEqualTo(204);
        assertMatchesContract(Method.DELETE, "/api/v1/account", deleted);

        problem(getSession(session), 401, ProblemCodes.UNAUTHENTICATED);
        problem(login(account, account.authKey()), 401, ProblemCodes.UNAUTHENTICATED);
        assertThat(jdbc.sql("select count(*) from owner_session where owner_id = ?").param(account.ownerId())
                .query(Long.class).single()).isZero();
        assertThat(json(post("/api/v1/auth/prelogin", emailBody(account.email()), account)).path("salt").asString())
                .isNotEqualTo(b64(account.salt()));
    }

    @Test
    void theDatabaseHasNoKeyAndNoTokenInPlaintext() {
        Account account = newAccount();
        post("/api/v1/auth/register", registerBody(account, account.ownerId()), account);
        String link = linkToken(emails.to(account.stored()).getLast());
        String pending = jdbc.sql("select r::text from pending_registration r where email = ?")
                .param(account.stored()).query(String.class).single();
        post("/api/v1/auth/confirm-email", tokenBody(link), account);
        Session session = session(login(account, account.authKey()));
        String owner = jdbc.sql("select o::text from owner o where id = ?").param(account.ownerId())
                .query(String.class).single();
        String sessions = String.join("|", jdbc.sql("select s::text from owner_session s where owner_id = ?")
                .param(account.ownerId()).query(String.class).list());

        List<String> secrets = new ArrayList<>();
        for (byte[] secret : List.of(account.authKey(), account.recoveryAuthKey(), base64Url(link),
                base64Url(session.token()), base64Url(session.csrf()))) {
            secrets.add(HexFormat.of().formatHex(secret));
            secrets.add(b64(secret));
            secrets.add(Base64.getUrlEncoder().withoutPadding().encodeToString(secret));
        }
        for (String dump : List.of(pending, owner, sessions)) {
            assertThat(dump).isNotBlank();
            for (String secret : secrets) {
                assertThat(dump).doesNotContain(secret);
            }
        }
        assertThat(owner).contains("$argon2id$v=19$m=19456,t=2,p=1$");
    }

    // Helpers

    private Account newAccount() {
        return new Account(newEmail(), UUID.randomUUID(), random(32), random(32), random(16), newClient());
    }

    /** A confirmed account. */
    private Account registered() {
        Account account = newAccount();
        assertThat(post("/api/v1/auth/register", registerBody(account, account.ownerId()), account).statusCode())
                .isEqualTo(201);
        String token = linkToken(emails.to(account.stored()).getLast());
        assertThat(post("/api/v1/auth/confirm-email", tokenBody(token), account).statusCode()).isEqualTo(204);
        return account;
    }

    private static String newEmail() {
        return "Owner." + NEXT.incrementAndGet() + "." + UUID.randomUUID().toString().substring(0, 8)
                + "@Example.KZ";
    }

    /** An address from a range for documentation tests, which the backend does not treat as a proxy. */
    private static String newClient() {
        int n = NEXT.incrementAndGet();
        return "198.18." + (n / 250) % 250 + "." + (n % 250 + 1);
    }

    private HttpResponse<String> post(String path, ObjectNode body, Account account) {
        return TestHttp.send("POST", url(path), body.toString(), "Origin", ORIGIN, "X-Forwarded-For",
                account.client());
    }

    private HttpResponse<String> login(Account account, byte[] authKey) {
        return post("/api/v1/auth/login", loginBody(account, authKey), account);
    }

    private HttpResponse<String> getSession(Session session) {
        return TestHttp.send("GET", url("/api/v1/auth/session"), null, session.withoutCsrf());
    }

    private static Session session(HttpResponse<String> login) {
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        List<String> cookies = login.headers().allValues("Set-Cookie");
        return new Session(value(cookie(cookies, "DL_SESSION")), value(cookie(cookies, "DL_CSRF")));
    }

    private static String cookie(List<String> cookies, String name) {
        return cookies.stream().filter(c -> c.startsWith(name + "=")).findFirst().orElseThrow();
    }

    private static String value(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
    }

    private static String linkToken(EmailMessage email) {
        Matcher link = LINK.matcher(email.text());
        assertThat(link.find()).as(email.text()).isTrue();
        return link.group(1);
    }

    private static ObjectNode registerBody(Account account, UUID ownerId) {
        ObjectNode body = JSON.createObjectNode()
                .put("ownerId", ownerId.toString())
                .put("email", account.email())
                .put("authKey", b64(account.authKey()))
                .put("recoveryAuthKey", b64(account.recoveryAuthKey()))
                .put("publicKey", b64(random(32)))
                .put("encryptedAccountKey", b64(random(FakeAnswers.WRAPPED_KEY_BYTES)))
                .put("encryptedAccountKeyByRecoveryKey", b64(random(FakeAnswers.WRAPPED_KEY_BYTES)))
                .put("encryptedPrivateKey", b64(random(1 + 12 + 64 + 16)))
                .put("language", "ru")
                .put("timeZone", "Asia/Almaty");
        body.set("kdf", kdf(account.salt()));
        return body;
    }

    private static ObjectNode kdf(byte[] salt) {
        return JSON.createObjectNode().put("algorithm", "argon2id13").put("opsLimit", 3)
                .put("memLimitBytes", 64 * 1024 * 1024).put("salt", b64(salt));
    }

    private static ObjectNode loginBody(Account account, byte[] authKey) {
        return JSON.createObjectNode().put("email", account.email()).put("authKey", b64(authKey));
    }

    private static ObjectNode emailBody(String email) {
        return JSON.createObjectNode().put("email", email);
    }

    private static ObjectNode tokenBody(String token) {
        return JSON.createObjectNode().put("token", token);
    }

    private static ObjectNode reauthBody(byte[] authKey) {
        return JSON.createObjectNode().put("authKey", b64(authKey));
    }

    private static ObjectNode passwordBody(byte[] currentKey, byte[] newKey, byte[] newSalt) {
        ObjectNode body = JSON.createObjectNode().put("currentAuthKey", b64(currentKey)).put("authKey", b64(newKey))
                .put("encryptedAccountKey", b64(random(FakeAnswers.WRAPPED_KEY_BYTES)));
        body.set("kdf", kdf(newSalt));
        return body;
    }

    private static ObjectNode recoveryBody(String email, byte[] recoveryAuthKey, byte[] newKey) {
        ObjectNode body = JSON.createObjectNode().put("email", email).put("recoveryAuthKey", b64(recoveryAuthKey))
                .put("authKey", b64(newKey)).put("encryptedAccountKey", b64(random(FakeAnswers.WRAPPED_KEY_BYTES)));
        body.set("kdf", kdf(random(16)));
        return body;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] base64Url(@Nullable String value) {
        return Base64.getUrlDecoder().decode(value);
    }
}
