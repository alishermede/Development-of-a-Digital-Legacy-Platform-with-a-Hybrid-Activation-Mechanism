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
        "GET, /api/v1/not-in-contract",
        "GET, /",
        "POST, /api/v1/health",
        "GET, /api/v1/dev/clock",
        "GET, /error",
    })
    void everythingElseIsUnauthenticated(String method, String path) {
        problem(send(method, url(path), null), 401, ProblemCodes.UNAUTHENTICATED);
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
