package kz.dlp.shared.security;

import static kz.dlp.TestHttp.problem;
import static kz.dlp.TestHttp.send;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.error.ProblemCodes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** Deny by default, over real HTTP, so that the servlet container's error dispatch is included. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class SecurityTests {

    @LocalServerPort
    int port;

    @Test
    void healthIsOpenWithSecurityHeadersAndNoCookie() {
        HttpResponse<String> response = send("GET", url("/api/v1/health"), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(
                value -> assertThat(value).contains("no-store"));
    }

    @ParameterizedTest
    @CsvSource({
        "GET, /api/v1/auth/session",
        "OPTIONS, /api/v1/auth/session",
        "PUT, /api/v1/auth/password",
        "GET, /api/v1/dev/clock",
        "PUT, /api/v1/dev/clock",
        "POST, /api/v1/dev/clock/advance",
        "GET, /error",
        "POST, /error",
    })
    void operationsWithASessionAndEverythingUnlistedAreUnauthenticated(String method, String path) {
        problem(send(method, url(path), null), 401, ProblemCodes.UNAUTHENTICATED);
    }

    @ParameterizedTest
    @CsvSource({
        "GET, /api/v1/not-in-contract",
        "POST, /api/v1/not-in-contract",
        "OPTIONS, /api/v1/not-in-contract",
        "GET, /",
        "POST, /api/v1/health",
        "DELETE, /api/v1/health",
        "GET, /api/v1/auth/login",
        "PUT, /api/v1/auth/login",
        "POST, /api/v1/auth/session",
        "PATCH, /api/v1/auth/password",
        "GET, /api/v1/auth/password/x",
        "TRACE, /api/v1/health",
        "PROPFIND, /api/v1/health",
        "FOO, /api/v1/auth/session",
    })
    void unknownPathsAndMethodsAreNotFound(String method, String path) {
        HttpResponse<String> response = send(method, url(path), null, "Origin", "http://127.0.0.1:8088");

        problem(response, 404, ProblemCodes.NOT_FOUND);
        assertThat(response.headers().firstValue("Allow")).isEmpty();
    }

    @Test
    void headIsAnsweredWhereGetIs() {
        HttpResponse<String> health = send("HEAD", url("/api/v1/health"), null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).isEmpty();

        assertThat(send("HEAD", url("/api/v1/auth/session"), null).statusCode()).isEqualTo(401);
        assertThat(send("HEAD", url("/api/v1/auth/login"), null).statusCode()).isEqualTo(404);
        assertThat(send("HEAD", url("/api/v1/not-in-contract"), null).statusCode()).isEqualTo(404);
        assertThat(send("HEAD", url("/api/v1/dev/clock"), null).statusCode()).isEqualTo(401);
    }

    @Test
    void optionsOnAnOpenPathListsItsMethods() {
        HttpResponse<String> health = send("OPTIONS", url("/api/v1/health"), null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.headers().firstValue("Allow")).hasValueSatisfying(
                allow -> assertThat(allow).contains("GET").doesNotContain("POST"));

        HttpResponse<String> login = send("OPTIONS", url("/api/v1/auth/login"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.headers().firstValue("Allow")).hasValueSatisfying(
                allow -> assertThat(allow).contains("POST").doesNotContain("GET"));
    }

    @Test
    void devEndpointsDoNotExistWithoutTheDemoProfile() {
        HttpResponse<String> response = send("GET", url("/api/v1/dev/clock"), null,
                "X-DL-Demo-Token", "any-value-of-at-least-thirty-two-chars");

        problem(response, 401, ProblemCodes.UNAUTHENTICATED);
    }

    @Test
    void htmlClientsStillGetProblemJson() {
        problem(send("GET", url("/api/v1/auth/session"), null, "Accept", "text/html"),
                401, ProblemCodes.UNAUTHENTICATED);
    }

    @Test
    void urlRejectedByTheFirewallIsInvalid() {
        // Spring Security rejects a semicolon in the path; the container's error page then writes the problem.
        problem(send("GET", url("/api/v1/health;x=1"), null), 422, ProblemCodes.INVALID);
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }
}
