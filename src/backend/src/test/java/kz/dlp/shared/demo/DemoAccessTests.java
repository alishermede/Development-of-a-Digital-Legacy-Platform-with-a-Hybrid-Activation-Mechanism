package kz.dlp.shared.demo;

import static kz.dlp.TestHttp.assertMatchesContract;
import static kz.dlp.TestHttp.json;
import static kz.dlp.TestHttp.problem;
import static kz.dlp.TestHttp.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.error.ProblemCodes;
import org.apache.coyote.AbstractProtocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

/** The demo profile over real HTTP: /dev/clock only on the 127.0.0.1 connector and only with the token. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"dl.demo.dev-port=0", "dl.demo.token=" + DemoAccessTests.TOKEN})
@ActiveProfiles("demo")
@Import(TestcontainersConfiguration.class)
class DemoAccessTests {

    static final String TOKEN = "test-only-demo-token-0123456789abcdef";
    static final String CLOCK = "/api/v1/dev/clock";
    static final String ADVANCE = "/api/v1/dev/clock/advance";

    @LocalServerPort
    int mainPort;

    @Autowired
    DevConnector dev;

    @Autowired
    DemoBusinessClock clock;

    @AfterEach
    void restoreSpeed() {
        clock.setSpeed(BigDecimal.valueOf(8640));
    }

    @Test
    void devConnectorListensOnLoopbackOnly() throws Exception {
        InetAddress address = ((AbstractProtocol<?>) dev.connector().getProtocolHandler()).getAddress();

        assertThat(address).isEqualTo(InetAddress.getByName("127.0.0.1"));
        assertThat(dev.connector().getLocalPort()).isPositive().isNotEqualTo(mainPort);
    }

    @Test
    void clockNeedsTheToken() {
        problem(send("GET", devUrl(CLOCK), null), 401, ProblemCodes.UNAUTHENTICATED);
        problem(send("GET", devUrl(CLOCK), null, "X-DL-Demo-Token", TOKEN + "x"), 401, ProblemCodes.UNAUTHENTICATED);

        HttpResponse<String> response = withToken("GET", CLOCK, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertMatchesContract(Request.Method.GET, CLOCK, response);
        assertThat(json(response).path("speed").decimalValue()).isEqualByComparingTo("8640");
    }

    @Test
    void mainPortAnswersAsWithoutTheDemoProfile() {
        HttpResponse<String> response = send("GET", "http://localhost:" + mainPort + CLOCK, null,
                "X-DL-Demo-Token", TOKEN);

        problem(response, 401, ProblemCodes.UNAUTHENTICATED);
    }

    @Test
    void devPortServesNothingElse() {
        problem(send("GET", devUrl("/api/v1/health"), null), 401, ProblemCodes.UNAUTHENTICATED);
        problem(withToken("GET", "/api/v1/health", null), 403, ProblemCodes.FORBIDDEN);
        problem(withToken("GET", "/api/v1/dev/unknown", null), 404, ProblemCodes.NOT_FOUND);
    }

    @Test
    void healthOnTheMainPortShowsTheDemoClock() {
        HttpResponse<String> response = send("GET", "http://localhost:" + mainPort + "/api/v1/health", null);

        assertThat(json(response).path("clock").path("demo").asBoolean()).isTrue();
    }

    @Test
    void speedCanBeChanged() {
        HttpResponse<String> response = withToken("PUT", CLOCK, "{\"speed\": 86400}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertMatchesContract(Request.Method.PUT, CLOCK, response);
        assertThat(json(response).path("speed").decimalValue()).isEqualByComparingTo("86400");
        assertThat(clock.speed()).isEqualByComparingTo("86400");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"speed\": 0}", "{\"speed\": 86401}", "{\"speed\": null}", "{}",
            "{\"speed\": \"fast\"}", "{\"speed\": "})
    void invalidSpeedIsRejected(String body) {
        problem(withToken("PUT", CLOCK, body), 422, ProblemCodes.INVALID);
        assertThat(clock.speed()).isEqualByComparingTo("8640");
    }

    @Test
    void advanceMovesBusinessTimeForward() {
        Instant before = clock.now();

        HttpResponse<String> response = withToken("POST", ADVANCE, "{\"duration\": \"P3D\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertMatchesContract(Request.Method.POST, ADVANCE, response);
        Instant now = Instant.parse(json(response).path("now").asString());
        assertThat(now).isAfterOrEqualTo(before.plus(Duration.ofDays(3)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "P0D", "3 days", "-P1D", "P3000000D", "P99999999999999999999D"})
    void invalidDurationIsRejected(String duration) {
        Instant before = clock.now();

        HttpResponse<String> response = withToken("POST", ADVANCE, "{\"duration\": \"" + duration + "\"}");

        JsonNode body = problem(response, 422, ProblemCodes.INVALID);
        assertMatchesContract(Request.Method.POST, ADVANCE, response);
        assertThat(body.path("detail").asString()).isEqualTo("Invalid value: duration.");
        assertThat(clock.now()).isBefore(before.plus(Duration.ofDays(1)));
    }

    private HttpResponse<String> withToken(String method, String path, String json) {
        return send(method, devUrl(path), json, "X-DL-Demo-Token", TOKEN);
    }

    private String devUrl(String path) {
        return "http://127.0.0.1:" + dev.connector().getLocalPort() + path;
    }
}
