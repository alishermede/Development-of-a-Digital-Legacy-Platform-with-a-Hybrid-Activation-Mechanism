package kz.dlp.shared.web;

import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.CollectionType;
import tools.jackson.databind.util.TokenBuffer;

/**
 * An array with {@code uniqueItems} that holds a value twice is 422 {@code INVALID}, never merged (contract,
 * "Conventions"). The generator turns exactly these arrays (for example {@code roles}) into a {@link Set},
 * which would drop the repeated value without a word. So every JSON array read into a {@code Set} is counted first,
 * and a set with fewer elements than the array is refused. The values are compared as the server reads them: the same
 * UUID in upper and lower case is the same value, and base64 strings are compared as bytes.
 *
 * <p>This applies to every {@code Set} the application's mapper reads, not only to the models of the contract. A
 * webhook controller would need its own mapper, as {@link StrictJson} says.
 *
 * <p>With no repeated values, {@code maxItems} on such an array is the {@code @Size} of the generated model.
 */
@Configuration(proxyBeanMethods = false)
class UniqueItems {

    @Bean
    JsonMapperBuilderCustomizer uniqueItemsInSets() {
        return builder -> builder.addModule(new SimpleModule("unique-items")
                .setDeserializerModifier(new ValueDeserializerModifier() {
                    @Override
                    public ValueDeserializer<?> modifyCollectionDeserializer(DeserializationConfig config,
                            CollectionType type, BeanDescription.Supplier description,
                            ValueDeserializer<?> deserializer) {
                        return Set.class.isAssignableFrom(type.getRawClass())
                                ? new NoRepeatedItems(deserializer)
                                : deserializer;
                    }
                }));
    }

    /** Reads the array into the set like the deserializer of Jackson, then compares the sizes. */
    static final class NoRepeatedItems extends DelegatingDeserializer {

        NoRepeatedItems(ValueDeserializer<?> delegate) {
            super(delegate);
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> delegate) {
            return new NoRepeatedItems(delegate);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.START_ARRAY)) {
                return super.deserialize(parser, context);
            }
            TokenBuffer array = context.bufferAsCopyOfValue(parser);
            int items = 0;
            try (JsonParser counter = array.asParserOnFirstToken(context)) {
                while (counter.nextToken() != JsonToken.END_ARRAY) {
                    counter.skipChildren();
                    items++;
                }
            }
            Object set;
            try (JsonParser copy = array.asParserOnFirstToken(context)) {
                set = super.deserialize(copy, context);
            }
            if (set instanceof Collection<?> collection && different(collection) != items) {
                // Not the value or the index: the message could reach a log.
                return context.reportInputMismatch(this, "An array with unique items holds a value twice");
            }
            return set;
        }

        // Java compares two byte arrays by identity, so a set keeps both of two equal ones.
        private static int different(Collection<?> set) {
            Set<Object> values = new HashSet<>();
            set.forEach(value -> values.add(value instanceof byte[] bytes ? ByteBuffer.wrap(bytes) : value));
            return values.size();
        }
    }
}
