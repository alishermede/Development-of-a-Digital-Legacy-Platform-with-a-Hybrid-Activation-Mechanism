package kz.dlp;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request.Method;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ProblemCodes;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.yaml.snakeyaml.Yaml;

/**
 * Every operation of the contract declares the errors that come before its own rules: no credentials, no CSRF token,
 * no {@code Origin}, a wrong parameter or body (contract, "Conventions"). The operations are read from openapi.yaml,
 * so a new one is checked too. Errors of one operation, such as a conflict, are checked where its rules are tested.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class ContractErrorsTests {

    private static final List<String> METHODS = List.of("get", "put", "post", "patch", "delete");
    private static final String TOKEN = "A".repeat(43);

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    TestOwners.Owner owner;

    /** One operation: the scheme is null for an operation without credentials. */
    record Operation(String method, String path, @Nullable String scheme, boolean jsonBody) {

        boolean changesWithSession() {
            return "ownerSession".equals(scheme) && !method.equals("GET");
        }

        /** The path with valid parameters, or with wrong ones; without parameters both are the same. */
        String path(boolean valid) {
            String query = path.contains("/mini/confirmations/") && method.equals("DELETE")
                    ? "?activationId=" + UUID.randomUUID() : "";
            return "/api/v1" + path.replace("{token}", valid ? TOKEN : "short")
                    .replaceAll("\\{[a-zA-Z]+Id}", valid ? UUID.randomUUID().toString() : "not-a-uuid") + query;
        }

        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    @BeforeEach
    void anOwner() {
        owner = TestOwners.create(jdbc, clock.now());
    }

    @Test
    void withoutCredentialsEveryClosedOperationIsUnauthenticated() {
        List<Operation> closed = operations().stream()
                .filter(operation -> operation.scheme() != null && !operation.path().equals("/auth/logout")).toList();
        assertThat(closed).hasSizeGreaterThan(40);
        for (Operation operation : closed) {
            check(operation, operation.path(true), 401, ProblemCodes.UNAUTHENTICATED);
        }
    }

    @Test
    void aChangeWithASessionNeedsTheCsrfTokenAndOneWithoutTheOrigin() {
        for (Operation operation : operations()) {
            if (operation.changesWithSession()) {
                check(operation, operation.path(true), 403, ProblemCodes.CSRF, "Cookie", "DL_SESSION=" + owner.session());
            } else if (operation.scheme() == null && operation.method().equals("POST")) {
                check(operation, operation.path(true), 403, ProblemCodes.FORBIDDEN);
            }
        }
    }

    @Test
    void wrongParametersAndBodiesAreInvalid() {
        String initData = TestInitData.of(1_000_001, clock.now());
        int wrongPaths = 0;
        for (Operation operation : operations()) {
            if (operation.path().startsWith("/dev/owner-clock")) {
                continue; // Without the demo profile these are 404 whatever the request is.
            }
            String[] credentials = operation.scheme() == null ? new String[] {"Origin", "https://stand.example.kz"}
                    : operation.scheme().equals("ownerSession") ? owner.headers("Accept", "*/*")
                    : new String[] {"X-Telegram-Init-Data", initData, "Accept", "*/*"};
            if (operation.path().contains("{")) {
                String[] all = operation.path().endsWith("/content") && operation.method().equals("PUT")
                        ? owner.headers("Content-Type", "application/octet-stream", "X-DL-Key-Version", "1")
                        : credentials;
                check(operation, operation.path(false), 422, ProblemCodes.INVALID, all);
                wrongPaths++;
            }
            if (operation.jsonBody()) {
                check(operation, operation.path(true), 422, ProblemCodes.INVALID, credentials);
            }
        }
        assertThat(wrongPaths).isGreaterThan(20);
        check(new Operation("GET", "/activation/history", "ownerSession", false), "/api/v1/activation/history?limit=0",
                422, ProblemCodes.INVALID, owner.headers());
        check(new Operation("DELETE", "/mini/confirmations/x", "telegramInitData", false),
                "/api/v1/mini/confirmations/" + UUID.randomUUID() + "?activationId=x", 422, ProblemCodes.INVALID,
                "X-Telegram-Init-Data", initData);
    }

    /** Contract, "Known limits": what these paths answer, although the contract does not define them. */
    @Test
    void theKnownLimitsOfUnknownPathsAreAsWritten() {
        TestHttp.problem(send("GET", "/api/v1/capsules/", null), 401, ProblemCodes.UNAUTHENTICATED);
        TestHttp.problem(send("GET", "/api/v1/capsules/", null, owner.headers()), 404, ProblemCodes.NOT_FOUND);
        TestHttp.problem(send("GET", "/api/v1/dev/clock/unknown", null), 401, ProblemCodes.UNAUTHENTICATED);
        TestHttp.problem(send("DELETE", "/api/v1/dev/clock", null), 401, ProblemCodes.UNAUTHENTICATED);
        TestHttp.problem(send("GET", "/api/v1/unknown;x=1", null), 422, ProblemCodes.INVALID);
        TestHttp.problem(send("GET", "/api/v1//unknown", null), 422, ProblemCodes.INVALID);
        HttpResponse<String> webhook = send("POST", "/api/v1/telegram/webhook", "{}");
        TestHttp.problem(webhook, 404, ProblemCodes.NOT_FOUND);
        TestHttp.assertMatchesContract(Method.POST, "/api/v1/telegram/webhook", webhook);
        TestHttp.problem(send("POST", "/api/v1/unknown", "{}", "Cookie", "DL_SESSION=" + owner.session()), 403,
                ProblemCodes.CSRF);
    }

    private void check(Operation operation, String path, int status, String code, String... headers) {
        HttpResponse<String> response = send(operation.method(), path, operation.jsonBody() ? "{\"unknown\":" : null,
                headers);
        assertThat(response.statusCode()).as("%s: %s", operation, response.body()).isEqualTo(status);
        TestHttp.problem(response, status, code);
        String contractPath = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        try {
            TestHttp.assertMatchesContract(Method.valueOf(operation.method()), contractPath, response);
        } catch (AssertionError e) {
            throw new AssertionError(operation + ": " + e.getMessage(), e);
        }
    }

    private HttpResponse<String> send(String method, String path, @Nullable String json, String... headers) {
        return TestHttp.send(method, "http://127.0.0.1:" + port + path, json, headers);
    }

    /** The operations of the main port, without the webhook, which is not served yet. */
    @SuppressWarnings("unchecked")
    private static List<Operation> operations() {
        Map<String, Object> contract;
        try {
            contract = new Yaml().load(Files.readString(Path.of(System.getProperty("dl.openapi.spec"))));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        List<Operation> operations = new ArrayList<>();
        ((Map<String, Map<String, Object>>) contract.get("paths")).forEach((path, item) -> {
            if (path.startsWith("/dev/clock") || path.equals("/telegram/webhook")) {
                return;
            }
            item.forEach((method, value) -> {
                if (METHODS.contains(method)) {
                    Map<String, Object> operation = (Map<String, Object>) value;
                    List<Map<String, Object>> security = (List<Map<String, Object>>) operation.getOrDefault("security",
                            contract.get("security"));
                    Map<String, Object> body = (Map<String, Object>) operation.get("requestBody");
                    operations.add(new Operation(method.toUpperCase(), path,
                            security.isEmpty() ? null : security.getFirst().keySet().iterator().next(),
                            body != null && ((Map<String, Object>) body.get("content")).containsKey("application/json")));
                }
            });
        });
        return operations;
    }
}
