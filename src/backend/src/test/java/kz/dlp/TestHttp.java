package kz.dlp;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real HTTP requests to a running test server, and checks of the responses against the contract. */
public final class TestHttp {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static @Nullable OpenApiInteractionValidator contract;

    private TestHttp() {
    }

    /**
     * Sends a request; a JSON body gets {@code Content-Type: application/json} and every request gets
     * {@code Accept: application/json}, like the cabinet, unless a header says otherwise. The Mini App sends no
     * {@code Accept} header (fetch then sends any type), which every operation accepts anyway.
     */
    public static HttpResponse<String> send(String method, String url, @Nullable String json, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .method(method, json == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json));
        request.setHeader("Accept", "application/json");
        if (json != null) {
            request.setHeader("Content-Type", "application/json");
        }
        for (int i = 0; i < headers.length; i += 2) {
            request.setHeader(headers[i], headers[i + 1]);
        }
        try {
            return CLIENT.send(request.build(), BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    /** Checks the error format of the contract and returns the body. */
    public static JsonNode problem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        JsonNode body = json(response);
        assertThat(body.path("status").asInt()).isEqualTo(status);
        assertThat(body.path("code").asString()).isEqualTo(code);
        assertThat(body.has("type")).isTrue();
        assertThat(body.has("title")).isTrue();
        assertThat(body.has("instance")).as("no request path in errors").isFalse();
        return body;
    }

    /** Fails if the response does not match the contract for this operation and status. */
    public static void assertMatchesContract(Request.Method method, String path, HttpResponse<String> response) {
        SimpleResponse.Builder actual = SimpleResponse.Builder.status(response.statusCode()).withBody(response.body());
        response.headers().firstValue("Content-Type").ifPresent(actual::withContentType);
        ValidationReport report = contract().validateResponse(path, method, actual.build());
        assertThat(report.hasErrors()).withFailMessage(() -> report.getMessages().toString()).isFalse();
    }

    /** The validator for prototype/api/openapi.yaml; paths include {@code /api/v1}. */
    public static synchronized OpenApiInteractionValidator contract() {
        if (contract == null) {
            try {
                String spec = Files.readString(Path.of(System.getProperty("dl.openapi.spec")));
                contract = OpenApiInteractionValidator.createForInlineApiSpecification(spec)
                        .withBasePathOverride("/api/v1")
                        .build();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return contract;
    }
}
