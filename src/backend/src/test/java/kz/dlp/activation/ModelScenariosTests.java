package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestPersons.Holder;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.activation.OwnerCase.Design;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * DIP-49: the scenarios exported from the Monte Carlo models (tests/simulation/dip49) on the real engine, PostgreSQL and
 * the HTTP API. The backend must reach every state at the time the model gives, to the millisecond. A difference is an
 * error in the model or in the backend.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "dl.web.origins=https://stand.example.kz")
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class, EvaluationConfiguration.class})
class ModelScenariosTests {

    private static final Path FILE = Path.of("../../tests/simulation/dip49/scenarios-for-backend.json");
    private static EvaluationResults results;

    @Autowired
    ApplicationContext context;

    EvaluationServer server;

    /** One scenario; its ID names the test. */
    record Scenario(String id, JsonNode json) {

        @Override
        public String toString() {
            return id;
        }
    }

    static Stream<Scenario> scenarios() throws Exception {
        List<Scenario> all = new ArrayList<>();
        JsonMapper.builder().build().readTree(Files.readString(FILE)).path("scenarios")
                .forEach(json -> all.add(new Scenario(json.path("id").asString(), json)));
        return all.stream();
    }

    @BeforeAll
    static void newResults() {
        results = new EvaluationResults("model-scenarios.md", "Scenario", "Persons asked", "Waiting period from",
                "Released", "Capsule available", "Last state");
    }

    @BeforeEach
    void begin() {
        server = EvaluationServer.of(context);
        server.channels().outage.clear();
        server.begin();
    }

    @Test
    void thereAreTwentyScenarios() throws Exception {
        assertThat(scenarios()).hasSize(20);
    }

    @ParameterizedTest
    @MethodSource("scenarios")
    void theBackendReachesEveryStateWhenTheModelDoes(Scenario scenario) {
        JsonNode policy = scenario.json().path("policy");
        OwnerCase owner = new OwnerCase(server, Design.HYBRID, new OwnerCase.Policy(policy.path("n").asInt(),
                policy.path("k").asInt(), policy.path("interval").asInt(), policy.path("waiting").asInt(),
                policy.path("capsuleDelay").asInt()));

        scenario.json().path("events").forEach(event -> act(owner, event));
        // The state right after the last event of an owner who came back; the next check-ins do not belong to the model.
        String afterEvents = owner.state();
        server.moveTo(at(owner, scenario.json().path("horizonMs")));

        JsonNode expected = scenario.json().path("expected");
        String state = expected.path("state").asString();
        List<Instant> asked = owner.reached("AWAITING_CONFIRMATION");
        List<Instant> waiting = owner.reached("WAITING_PERIOD");
        List<Instant> released = owner.reached("RELEASED");
        Instant available = available(owner);
        if ("ACTIVE".equals(state)) {
            assertThat(afterEvents).isEqualTo("ACTIVE");
            assertThat(owner.state()).as("up to the horizon").isNotEqualTo("RELEASED");
        } else {
            assertThat(owner.state()).isEqualTo(state);
        }
        // After an answer the owner of A06 is silent again: later questions are a new episode.
        Instant lastEvent = at(owner, scenario.json().path("events").path(
                scenario.json().path("events").size() - 1).path("atMs"));
        List<Instant> askedInEpisode = "ACTIVE".equals(state)
                ? asked.stream().filter(time -> !time.isAfter(lastEvent)).toList() : asked;
        assertThat(askedInEpisode).as("trusted persons asked").isEqualTo(times(owner, expected.path("askedMs")));
        assertThat(waiting).as("waiting period from").isEqualTo(times(owner, expected.path("waitingMs")));
        assertThat(released).as("released").isEqualTo(times(owner, expected.path("releasedMs")));
        assertThat(available == null ? List.of() : List.of(available)).as("capsule available")
                .isEqualTo(times(owner, expected.path("availableMs")));
        results.row(scenario.id(), elapsed(owner, askedInEpisode), elapsed(owner, waiting), elapsed(owner, released),
                available == null ? "never" : owner.elapsed(available), state);
    }

    /** The order of events at the same time: the owner, the due events, the trusted persons. */
    private void act(OwnerCase owner, JsonNode event) {
        Instant at = at(owner, event.path("atMs"));
        String type = event.path("type").asString();
        if (type.equals("CANCEL") || type.equals("ANSWER")) {
            server.moveTo(at.minusMillis(1));
            server.tickTo(at);
            if (type.equals("ANSWER")) {
                owner.answerBySms();
            } else if ("RELEASED".equals(owner.state())) {
                owner.client().problem(409, "RELEASED", "POST", "/api/v1/activation/cancel", owner.reauth());
            } else {
                owner.cancel();
            }
            return;
        }
        server.moveTo(at);
        if (type.equals("REPORT")) {
            owner.report(owner.trusted.get(event.path("person").asInt()));
        } else {
            assertThat(type).isEqualTo("CONFIRM");
            Holder holder = owner.trusted.get(event.path("person").asInt());
            if (event.path("afterQuorum").asBoolean()) {
                // The waiting period runs already: the contract refuses the confirmation, and the model ignores it.
                owner.mini(holder, "GET", "/api/v1/mini/confirmations/" + owner.id, null, 409,
                        "NOT_AWAITING_CONFIRMATION");
            } else {
                owner.confirm(holder);
            }
        }
    }

    private @Nullable Instant available(OwnerCase owner) {
        return server.jdbc().sql("select available_at from released_capsule where owner_id = ?").param(owner.id)
                .query(OffsetDateTime.class).optional().map(OffsetDateTime::toInstant).orElse(null);
    }

    private static Instant at(OwnerCase owner, JsonNode milliseconds) {
        return owner.start.plus(Duration.ofMillis(milliseconds.asLong()));
    }

    private static List<Instant> times(OwnerCase owner, JsonNode milliseconds) {
        return milliseconds.isNull() ? List.of() : List.of(at(owner, milliseconds));
    }

    private static String elapsed(OwnerCase owner, List<Instant> times) {
        return times.isEmpty() ? "never" : owner.elapsed(times.getFirst());
    }
}
