package kz.dlp.shared.web;

import com.fasterxml.jackson.annotation.Nulls;
import java.time.OffsetDateTime;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.ext.javatime.deser.InstantDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

/**
 * Request bodies are read with the JSON types of the contract: a value of a wrong type is 422 {@code INVALID}
 * (contract, "Conventions"), never converted.
 *
 * <ul>
 *   <li>A string field takes only a JSON string: {@code 5} or {@code true} is not turned into {@code "5"}.</li>
 *   <li>An integer field takes only a JSON integer: neither {@code "5"} nor {@code 1.5} (which Jackson would cut to
 *       1). A number takes no string, a boolean only {@code true} or {@code false}, an enum only its name, a
 *       date-time no number (Jackson would read it as seconds since 1970).</li>
 *   <li>Binary values ({@code format: byte}) take only a Base64 string, not an array of numbers.</li>
 *   <li>No array may contain {@code null}: the contract refuses an explicit {@code null}, and Jackson would pass it
 *       on to code that expects a value. A field that is {@code null} itself is refused by the generated models.</li>
 *   <li>No string may contain U+0000. PostgreSQL cannot store it in {@code text}, so it would end in 500, and no
 *       field of the contract needs it.</li>
 * </ul>
 *
 * The contract exempts the body of {@code POST /telegram/webhook}, which is Telegram's. The bot reads its updates by
 * long polling with the mapper of its library, so these settings never reach them; a webhook controller would need
 * its own mapper.
 */
@Configuration(proxyBeanMethods = false)
class StrictJson {

    @Bean
    JsonMapperBuilderCustomizer strictJsonTypes() {
        return builder -> builder
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .withCoercionConfig(LogicalType.Integer, config -> config
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(LogicalType.Float, config -> config
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(LogicalType.Boolean, config -> config
                        .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail))
                .changeDefaultNullHandling(nulls -> nulls.withContentNulls(Nulls.FAIL))
                .addModule(new SimpleModule("strict-json")
                        .addDeserializer(String.class, new Strings())
                        .addDeserializer(byte[].class, new Bytes())
                        .addDeserializer(OffsetDateTime.class, DateTimes.offsetDateTime()));
    }

    /** Only a JSON string, without U+0000. */
    static final class Strings extends StdScalarDeserializer<String> {

        Strings() {
            super(String.class);
        }

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (String) context.handleUnexpectedToken(String.class, parser);
            }
            String value = parser.getString();
            if (value.indexOf('\u0000') >= 0) {
                // Not handleWeirdStringValue: its message would repeat the value in a log.
                return context.reportInputMismatch(this, "A string contains U+0000");
            }
            return value;
        }

        @Override
        public LogicalType logicalType() {
            return LogicalType.Textual;
        }
    }

    /** Only a Base64 JSON string. */
    static final class Bytes extends StdScalarDeserializer<byte[]> {

        Bytes() {
            super(byte[].class);
        }

        @Override
        public byte[] deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (byte[]) context.handleUnexpectedToken(byte[].class, parser);
            }
            return parser.getBinaryValue(context.getBase64Variant());
        }

        @Override
        public LogicalType logicalType() {
            return LogicalType.Binary;
        }
    }

    /** Only a JSON string, read by the date-time deserializer of Jackson (the generated models use OffsetDateTime). */
    static final class DateTimes extends DelegatingDeserializer {

        DateTimes(ValueDeserializer<?> delegate) {
            super(delegate);
        }

        @SuppressWarnings("unchecked")
        static ValueDeserializer<OffsetDateTime> offsetDateTime() {
            ValueDeserializer<?> strict = new DateTimes(InstantDeserializer.OFFSET_DATE_TIME);
            return (ValueDeserializer<OffsetDateTime>) strict;
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> delegate) {
            return new DateTimes(delegate);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.handleUnexpectedToken(handledType(), parser);
            }
            return super.deserialize(parser, context);
        }
    }
}
