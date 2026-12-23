package kz.dlp.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.json.JsonMapper;

/** Arrays read into a set, like {@code roles} and {@code recipientIds} of the generated models. */
class UniqueItemsTests {

    static final JsonMapper JSON = mapper();

    static JsonMapper mapper() {
        JsonMapper.Builder builder = JsonMapper.builder();
        new UniqueItems().uniqueItemsInSets().customize(builder);
        return builder.build();
    }

    enum Role { TRUSTED_PERSON, RECIPIENT }

    record Body(@JsonDeserialize(as = LinkedHashSet.class) Set<Role> roles, Set<UUID> ids, List<String> names) {
    }

    static final String ID = "6f1c2c3e-58d4-4c5e-9f1a-0d9e6a7b8c9d";

    @Test
    void distinctItemsAreReadInTheirOrder() {
        Body body = JSON.readValue("{\"roles\":[\"RECIPIENT\",\"TRUSTED_PERSON\"],\"ids\":[\"" + ID + "\"],"
                + "\"names\":[\"a\",\"a\"]}", Body.class);

        assertThat(body.roles()).containsExactly(Role.RECIPIENT, Role.TRUSTED_PERSON);
        assertThat(body.ids()).containsExactly(UUID.fromString(ID));
        // A list has no uniqueItems in the contract: its repeated values stay.
        assertThat(body.names()).containsExactly("a", "a");
    }

    @Test
    void aRepeatedItemOfASetIsRefusedWithoutTheValue() {
        assertThatThrownBy(() -> JSON.readValue("{\"roles\":[\"RECIPIENT\",\"RECIPIENT\"]}", Body.class))
                .isInstanceOf(JacksonException.class).message().doesNotContain("RECIPIENT\"");
        // The same UUID in another letter case is the same value.
        assertThatThrownBy(() -> JSON.readValue("{\"ids\":[\"" + ID + "\",\"" + ID.toUpperCase() + "\"]}",
                Body.class)).isInstanceOf(JacksonException.class).message().doesNotContain(ID);
    }

    /** Together with {@link StrictJson}, as in the application, in either order of the two settings. */
    @Test
    void nullInASetIsRefusedWithTheStrictTypes() {
        JsonMapper.Builder strictFirst = JsonMapper.builder();
        new StrictJson().strictJsonTypes().customize(strictFirst);
        new UniqueItems().uniqueItemsInSets().customize(strictFirst);
        JsonMapper.Builder uniqueFirst = JsonMapper.builder();
        new UniqueItems().uniqueItemsInSets().customize(uniqueFirst);
        new StrictJson().strictJsonTypes().customize(uniqueFirst);

        for (JsonMapper json : List.of(strictFirst.build(), uniqueFirst.build())) {
            for (String body : List.of("{\"roles\":[null]}", "{\"roles\":[\"RECIPIENT\",null]}", "{\"ids\":[null]}",
                    "{\"ids\":[\"" + ID + "\",null]}")) {
                assertThatThrownBy(() -> json.readValue(body, Body.class)).as(body)
                        .isInstanceOf(JacksonException.class);
            }
            assertThatThrownBy(() -> json.readValue("{\"roles\":[\"RECIPIENT\",\"RECIPIENT\"]}", Body.class))
                    .isInstanceOf(JacksonException.class);
        }
    }

    @Test
    void emptyAndMissingSetsStayAsTheyWere() {
        assertThat(JSON.readValue("{\"roles\":[]}", Body.class).roles()).isEmpty();
        assertThat(JSON.readValue("{}", Body.class).roles()).isNull();
    }
}
