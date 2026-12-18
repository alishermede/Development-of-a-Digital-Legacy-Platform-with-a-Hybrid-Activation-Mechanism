package kz.dlp;

import static com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Checks real responses, with the security filters, against prototype/api/openapi.yaml. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ContractValidationTests {

    @Autowired
    WebApplicationContext context;

    MockMvc mvc;
    OpenApiInteractionValidator contract = TestHttp.contract();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void healthMatchesContract() throws Exception {
        mvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(openApi().isValid(contract));
    }

    @Test
    void unknownSessionGetsTheContractProblem() throws Exception {
        mvc.perform(get("/api/v1/auth/session").cookie(new Cookie("DL_SESSION", "unknown")))
                .andExpect(status().isUnauthorized())
                .andExpect(openApi().isValid(contract));
    }

    @Test
    void validatorRejectsPathOutsideContract() {
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/not-in-contract"))
                .andExpect(openApi().isValid(contract)))
                .hasMessageContaining("validation.request.path.missing");
    }
}
