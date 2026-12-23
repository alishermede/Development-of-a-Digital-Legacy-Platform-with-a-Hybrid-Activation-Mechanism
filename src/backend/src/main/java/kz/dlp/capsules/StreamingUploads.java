package kz.dlp.capsules;

import java.io.IOException;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;

/**
 * Request bodies of type {@link Resource} ({@code uploadCapsuleContent}) arrive as a stream of the request. Spring's
 * own converter reads such a body into one byte array first: 50 MB per upload in memory. Only reading is changed;
 * responses with a {@link Resource} still go through Spring's converter.
 */
@Configuration(proxyBeanMethods = false)
class StreamingUploads {

    @Bean
    ServerHttpMessageConvertersCustomizer streamingResourceBodies() {
        return builder -> builder.addCustomConverter(new StreamingResourceReader());
    }

    static final class StreamingResourceReader extends AbstractHttpMessageConverter<Resource> {

        StreamingResourceReader() {
            super(MediaType.APPLICATION_OCTET_STREAM);
        }

        @Override
        protected boolean supports(Class<?> type) {
            return Resource.class == type;
        }

        @Override
        public boolean canWrite(Class<?> type, MediaType mediaType) {
            return false;
        }

        @Override
        protected Resource readInternal(Class<? extends Resource> type, HttpInputMessage input) throws IOException {
            return new InputStreamResource(input.getBody());
        }

        @Override
        protected void writeInternal(Resource resource, HttpOutputMessage output) {
            throw new UnsupportedOperationException("Only reads request bodies");
        }
    }
}
