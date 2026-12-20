package kz.dlp.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import kz.dlp.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every operation without a body accepts any {@code Accept} header; operations with a body keep their media types.
 * Over HTTP the same is checked by every test, because {@code TestHttp} sends {@code Accept: application/json} like
 * the cabinet. The Mini App sends no {@code Accept} header, so fetch asks for any type.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class NoBodyOperationsTests {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    void operationsWithoutABodyDoNotCheckAccept() {
        List<Map.Entry<RequestMappingInfo, HandlerMethod>> noBody = mapping.getHandlerMethods().entrySet().stream()
                .filter(entry -> NoBodyOperations.answersWithoutBody(entry.getValue().getMethod()))
                .toList();

        assertThat(noBody).as("operations of the contract that answer without a body").hasSizeGreaterThan(3);
        assertThat(noBody).allSatisfy(entry -> assertThat(entry.getKey().getProducesCondition().isEmpty())
                .as(entry.getValue().toString()).isTrue());
    }

    @Test
    void operationsWithABodyKeepTheirMediaTypes() {
        assertThat(mapping.getHandlerMethods().entrySet()).anySatisfy(entry -> {
            assertThat(NoBodyOperations.answersWithoutBody(entry.getValue().getMethod())).isFalse();
            assertThat(entry.getKey().getProducesCondition().getProducibleMediaTypes())
                    .extracting(Object::toString).contains("application/json");
        });
    }
}
