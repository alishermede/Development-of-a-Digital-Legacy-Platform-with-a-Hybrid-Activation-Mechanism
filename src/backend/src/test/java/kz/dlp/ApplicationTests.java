package kz.dlp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.GitProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ApplicationTests {

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired(required = false)
    GitProperties git;

    @Value("${dl.version}")
    String projectVersion;

    @Test
    void connectsToPostgres() {
        String version = jdbc.sql("show server_version").query(String.class).single();
        assertThat(version).startsWith("18.");
    }

    @Test
    void healthIsServedThroughGeneratedInterface() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/health")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = JsonMapper.builder().build().readTree(response.body());
        assertThat(body.path("status").asString()).isEqualTo("UP");
        // A build inside git records its commit in git.properties. Outside git (a source archive) the file is
        // written without a commit ID. tests/docker/smoke.sh checks in CI that the commit is really there.
        String commit = git == null ? null : git.getShortCommitId();
        assertThat(body.path("version").asString()).isEqualTo(commit == null ? projectVersion : commit);
        assertThat(body.path("clock").path("demo").asBoolean()).isFalse();
    }
}
