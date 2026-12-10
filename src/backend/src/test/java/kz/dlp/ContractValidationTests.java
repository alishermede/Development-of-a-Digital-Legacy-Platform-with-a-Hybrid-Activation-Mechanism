package kz.dlp;

import static com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Checks real responses against prototype/api/openapi.yaml. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ContractValidationTests {

    @Autowired
    WebApplicationContext context;

    MockMvc mvc;
    OpenApiInteractionValidator contract;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String spec = Files.readString(Path.of(System.getProperty("dl.openapi.spec")));
        contract = OpenApiInteractionValidator.createForInlineApiSpecification(spec)
                .withBasePathOverride("/api/v1")
                .build();
    }

    @Test
    void healthMatchesContract() throws Exception {
        mvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(contract));
    }

    @Test
    void validatorRejectsPathOutsideContract() {
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/not-in-contract"))
                .andExpect(openApi().isValid(contract)))
                .hasMessageContaining("validation.request.path.missing");
    }
}
