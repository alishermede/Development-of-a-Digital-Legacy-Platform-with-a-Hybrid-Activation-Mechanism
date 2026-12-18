package kz.dlp;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request.Method;
import java.net.http.HttpResponse;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/** JSON requests of one owner's browser to the test server, each checked against the contract. */
public final class OwnerClient {

    private final String base;
    private final TestOwners.Owner owner;

    public OwnerClient(int port, TestOwners.Owner owner) {
        this.base = "http://127.0.0.1:" + port;
        this.owner = owner;
    }

    public TestOwners.Owner owner() {
        return owner;
    }

    /** Sends the request and checks the response against the contract, whatever its status. */
    public HttpResponse<String> send(String method, String path, @Nullable String json, String... headers) {
        HttpResponse<String> response = TestHttp.send(method, base + path, json, owner.headers(headers));
        TestHttp.assertMatchesContract(Method.valueOf(method), path, response);
        return response;
    }

    /** Sends the request and returns the JSON body of the expected status. */
    public JsonNode expect(int status, String method, String path, @Nullable String json) {
        HttpResponse<String> response = send(method, path, json);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? MissingNode.getInstance() : TestHttp.json(response);
    }

    /** Sends the request and checks the problem of the expected status and code. */
    public JsonNode problem(int status, String code, String method, String path, @Nullable String json) {
        return TestHttp.problem(send(method, path, json), status, code);
    }
}
