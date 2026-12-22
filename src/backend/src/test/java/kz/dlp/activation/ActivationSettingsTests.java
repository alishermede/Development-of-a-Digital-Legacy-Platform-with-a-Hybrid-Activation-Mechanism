package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import kz.dlp.ClockedTestConfiguration;
import kz.dlp.OwnerClient;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ProblemCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** Owner-level activation settings over real HTTP, against the contract (DIP-39). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
class ActivationSettingsTests {

    private static final String SETTINGS = "/api/v1/activation/settings";

    @LocalServerPort
    int port;

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    OwnerClient owner;

    @BeforeEach
    void newOwner() {
        owner = new OwnerClient(port, TestOwners.create(jdbc, clock.now()));
    }

    @Test
    void defaultsBeforeTheFirstSave() {
        JsonNode defaults = owner.expect(200, "GET", SETTINGS, null);
        assertThat(defaults.toString()).isEqualTo("{\"checkInIntervalDays\":30,\"checkInTime\":\"10:00\","
                + "\"timeZone\":\"Asia/Almaty\",\"channels\":[\"TELEGRAM\"],\"k\":2,\"waitingPeriodDays\":7}");

        owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"TRUSTED_PERSON\"],\"name\":\"A\",\"phone\":\"+77010000001\"}");
        assertThat(owner.expect(200, "GET", SETTINGS, null).path("k").asInt())
                .as("one trusted person: the default k is 1 (FR-ACT-04)").isEqualTo(1);
        owner.expect(201, "POST", "/api/v1/persons",
                "{\"roles\":[\"TRUSTED_PERSON\"],\"name\":\"B\",\"phone\":\"+77010000002\"}");
        assertThat(owner.expect(200, "GET", SETTINGS, null).path("k").asInt()).isEqualTo(2);
    }

    @Test
    void savedSettingsComeBackWithTheTotalSilence() {
        JsonNode result = owner.expect(200, "PUT", SETTINGS, settings(7, "18:30", "Asia/Aqtobe", "\"SMS\",\"TELEGRAM\"", 3,
                14));
        assertThat(result.path("totalSilenceDays").asInt()).as("7 + 3 (FR-ACT-03)").isEqualTo(10);
        assertThat(result.path("rekeyRequired").asBoolean()).isFalse();
        assertThat(owner.expect(200, "GET", SETTINGS, null).toString()).isEqualTo("{\"checkInIntervalDays\":7,"
                + "\"checkInTime\":\"18:30\",\"timeZone\":\"Asia/Aqtobe\",\"channels\":[\"SMS\",\"TELEGRAM\"],"
                + "\"k\":3,\"waitingPeriodDays\":14}");
        assertThat(owner.expect(200, "PUT", SETTINGS, settings(1, "10:00", "Asia/Almaty", "\"TELEGRAM\"", 1, 1))
                .path("totalSilenceDays").asInt()).isEqualTo(4);
    }

    @Test
    void valuesOutOfRangeAreRefused() {
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(181, "10:00", "Asia/Almaty", "\"SMS\"", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "24:00", "Asia/Almaty", "\"SMS\"", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "10:00", "Mars/Olympus", "\"SMS\"", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "10:00", "Asia/Almaty", "", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "10:00", "Asia/Almaty", "\"EMAIL\"", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "10:00", "Asia/Almaty", "\"SMS\"", 6, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "10:00", "Asia/Almaty", "\"SMS\"", 2, 61));
        // Each channel at most once: a repeated one is refused, not merged.
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS,
                settings(30, "10:00", "Asia/Almaty", "\"SMS\",\"SMS\"", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS,
                settings(30, "10:00", "Asia/Almaty", "\"SMS\",\"TELEGRAM\",\"SMS\"", 2, 7));
        // No null in the array: not an error of the server, and not dropped.
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS, settings(30, "10:00", "Asia/Almaty", "null", 2, 7));
        owner.problem(422, ProblemCodes.INVALID, "PUT", SETTINGS,
                settings(30, "10:00", "Asia/Almaty", "\"SMS\",null", 2, 7));
        assertThat(owner.expect(200, "GET", SETTINGS, null).path("checkInIntervalDays").asInt()).isEqualTo(30);
    }

    private static String settings(int interval, String time, String zone, String channels, int k, int waiting) {
        return "{\"checkInIntervalDays\":" + interval + ",\"checkInTime\":\"" + time + "\",\"timeZone\":\"" + zone
                + "\",\"channels\":[" + channels + "],\"k\":" + k + ",\"waitingPeriodDays\":" + waiting + "}";
    }
}
