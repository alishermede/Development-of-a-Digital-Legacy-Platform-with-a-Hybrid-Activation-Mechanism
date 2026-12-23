package kz.dlp.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The JSON types of request bodies, with the mapper settings of {@link StrictJson}: one field of each Java type that
 * the generated models use, and an enum with a creator like theirs.
 */
class StrictJsonTests {

    static final JsonMapper JSON = strict();

    static JsonMapper strict() {
        JsonMapper.Builder builder = JsonMapper.builder();
        new StrictJson().strictJsonTypes().customize(builder);
        return builder.build();
    }

    record Nested(String name) {
    }

    record Body(String text, Integer count, Boolean flag, BigDecimal amount, UUID id, OffsetDateTime at,
            byte[] bytes, Kind kind, List<String> names, Set<Kind> kinds, List<Nested> items,
            Nested nested) {
    }

    enum Kind {
        KK("kk"), RU("ru");

        private final String value;

        Kind(String value) {
            this.value = value;
        }

        @JsonValue
        String value() {
            return value;
        }

        @JsonCreator
        static Kind fromValue(String value) {
            for (Kind kind : values()) {
                if (kind.value.equals(value)) {
                    return kind;
                }
            }
            throw new IllegalArgumentException("Unexpected value");
        }
    }

    static final String VALID = """
            {"text": "a", "count": 3, "flag": true, "amount": 1.5, "id": "6f1c2c3e-58d4-4c5e-9f1a-0d9e6a7b8c9d",
             "at": "2026-12-24T09:00:00Z", "bytes": "AQID", "kind": "ru", "names": ["a", "b"],
             "kinds": ["kk", "ru"], "items": [{"name": "i"}], "nested": {"name": "n"}}""";

    @Test
    void valuesOfTheRightTypeAreRead() {
        Body body = JSON.readValue(VALID, Body.class);

        assertThat(body.count()).isEqualTo(3);
        assertThat(body.amount()).isEqualByComparingTo("1.5");
        assertThat(body.bytes()).containsExactly(1, 2, 3);
        assertThat(body.kind()).isEqualTo(Kind.RU);
        assertThat(JSON.readValue(VALID.replace("1.5", "2"), Body.class).amount()).isEqualByComparingTo("2");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "\"text\": 5", "\"text\": true", "\"text\": 1.5", "\"text\": {}", "\"text\": \"a\\u0000b\"",
        "\"count\": \"3\"", "\"count\": 3.5", "\"count\": 3.0", "\"count\": true", "\"count\": \"\"",
        "\"flag\": \"true\"", "\"flag\": 1", "\"flag\": 0.0",
        "\"amount\": \"1.5\"", "\"amount\": true",
        "\"id\": 5",
        "\"at\": 0", "\"at\": 1.5",
        "\"bytes\": [1, 2, 3]", "\"bytes\": 5",
        "\"kind\": 0", "\"kind\": true",
        "\"names\": [\"a\", 5]", "\"names\": [\"a\\u0000\"]",
        "\"names\": [null]", "\"names\": [\"a\", null]", "\"kinds\": [\"ru\", null]", "\"items\": [null]",
        "\"nested\": \"\"", "\"nested\": 5", "\"nested\": {\"name\": 5}",
    })
    void aValueOfAnotherTypeOrWithNulIsRefused(String field) {
        String name = field.substring(0, field.indexOf(':'));
        String json = VALID.replaceFirst(Pattern.quote(name) + ": (\\{[^}]*\\}|\\[[^]]*\\]|[^,}]+)",
                Matcher.quoteReplacement(field));
        assertThat(json).contains(field);

        assertThatThrownBy(() -> JSON.readValue(json, Body.class)).isInstanceOf(JacksonException.class);
    }

    /** These settings refuse null only inside arrays; a null field is refused by the annotations of the models. */
    @Test
    void aFieldThatIsNullIsLeftToTheModel() {
        Body body = JSON.readValue("""
                {"text": null, "count": null, "names": null, "kinds": null, "nested": null,
                 "items": [{"name": null}]}""", Body.class);

        assertThat(body.text()).isNull();
        assertThat(body.names()).isNull();
        assertThat(body.kinds()).isNull();
        assertThat(body.items()).containsExactly(new Nested(null));
    }

    @Test
    void theMessageDoesNotRepeatAStringWithNul() {
        assertThatThrownBy(() -> JSON.readValue(VALID.replace("\"text\": \"a\"", "\"text\": \"secret\\u0000\""),
                Body.class))
                .isInstanceOf(JacksonException.class)
                .message().doesNotContain("secret");
    }
}
