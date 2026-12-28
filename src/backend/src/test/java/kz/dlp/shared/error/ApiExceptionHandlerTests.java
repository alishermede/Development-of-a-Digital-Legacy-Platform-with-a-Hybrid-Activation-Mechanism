package kz.dlp.shared.error;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Error mapping without the application context: every error is a problem with a code and no submitted values. */
class ApiExceptionHandlerTests {

    static final String SECRET = "secret-value-7f3a";

    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new TestController())
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    @Test
    void unexpectedErrorRevealsNothing() throws Exception {
        problem(mvc.perform(get("/fail")), 500, ProblemCodes.INTERNAL)
                .andExpect(jsonPath("$.detail").doesNotExist())
                .andExpect(content().string(not(containsString(SECRET))));
    }

    @Test
    void apiExceptionKeepsItsCodeAndDetail() throws Exception {
        problem(mvc.perform(get("/conflict")), 409, "STALE_VERSION")
                .andExpect(jsonPath("$.detail").value("The capsule has changed."));
    }

    @Test
    void malformedJsonIsInvalid() throws Exception {
        problem(postJson("{\"name\": "), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("The request is malformed or a value is out of range."));
    }

    @Test
    void wrongTypeIsInvalidWithoutTheValue() throws Exception {
        problem(postJson("{\"name\": \"a\", \"count\": \"" + SECRET + "\"}"), 422, ProblemCodes.INVALID)
                .andExpect(content().string(not(containsString(SECRET))));
    }

    @Test
    void explicitNullAndRangeNameTheFields() throws Exception {
        problem(postJson("{\"name\": null, \"count\": 0}"), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("Invalid value: count, name."));
    }

    @Test
    void pathAndHeaderErrorsNameTheParameter() throws Exception {
        problem(mvc.perform(get("/items/" + SECRET)), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("Invalid value: id."));
        problem(mvc.perform(get("/header")), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("Invalid value: X-Test."));
    }

    @Test
    void outOfRangeParametersAreNamedAsTheClientSendsThem() throws Exception {
        // The name of the header or path variable, never the name of the Java parameter behind it.
        problem(mvc.perform(get("/range").header("X-Count", "0")), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("Invalid value: X-Count."));
        problem(mvc.perform(get("/pages/0")), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("Invalid value: number."));
    }

    @Test
    void constraintViolationNamesTheFields() throws Exception {
        problem(mvc.perform(get("/violation")), 422, ProblemCodes.INVALID)
                .andExpect(jsonPath("$.detail").value("Invalid value: count, name."));
    }

    @Test
    void protocolErrorsHaveGenericCodes() throws Exception {
        // The contract has no 405: a method that the path does not have is a path that does not exist.
        problem(mvc.perform(delete("/fail")), 404, ProblemCodes.NOT_FOUND)
                .andExpect(header().doesNotExist("Allow"));
        problem(mvc.perform(post("/body").contentType(MediaType.TEXT_PLAIN).content("x")),
                415, ProblemCodes.UNSUPPORTED_MEDIA_TYPE);
        problem(mvc.perform(get("/json").accept(MediaType.APPLICATION_XML)), 406, ProblemCodes.NOT_ACCEPTABLE);
    }

    @Test
    void securityErrorsHaveGenericCodes() throws Exception {
        problem(mvc.perform(get("/anonymous")), 401, ProblemCodes.UNAUTHENTICATED);
        problem(mvc.perform(get("/denied")), 403, ProblemCodes.FORBIDDEN);
    }

    @Test
    void htmlClientsStillGetProblemJson() throws Exception {
        problem(mvc.perform(get("/fail").accept(MediaType.TEXT_HTML)), 500, ProblemCodes.INTERNAL);
    }

    private ResultActions postJson(String json) throws Exception {
        return mvc.perform(post("/body").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static ResultActions problem(ResultActions result, int status, String code) throws Exception {
        return result
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").exists())
                .andExpect(jsonPath("$.title").exists())
                .andExpect(jsonPath("$.instance").doesNotExist());
    }

    record Body(@NotNull @Nullable String name, @Min(1) int count) {
    }

    @RestController
    static class TestController {

        private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

        @GetMapping("/fail")
        void fail() {
            throw new IllegalStateException(SECRET);
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ApiException(HttpStatus.CONFLICT, "STALE_VERSION", "The capsule has changed.");
        }

        @PostMapping(path = "/body", consumes = MediaType.APPLICATION_JSON_VALUE)
        void body(@Valid @RequestBody Body body) {
        }

        @GetMapping("/items/{id}")
        void item(@PathVariable("id") UUID id) {
        }

        @GetMapping("/header")
        void header(@RequestHeader("X-Test") String value) {
        }

        @GetMapping("/range")
        void range(@Min(1) @RequestHeader(value = "X-Count") Integer javaCount) {
        }

        @GetMapping("/pages/{number}")
        void page(@Min(1) @PathVariable("number") int javaNumber) {
        }

        @GetMapping(path = "/json", produces = MediaType.APPLICATION_JSON_VALUE)
        Map<String, String> json() {
            return Map.of("a", "b");
        }

        @GetMapping("/violation")
        void violation() {
            throw new ConstraintViolationException(validator.validate(new Body(null, 0)));
        }

        @GetMapping("/anonymous")
        void anonymous() {
            throw new InsufficientAuthenticationException(SECRET);
        }

        @GetMapping("/denied")
        void denied() {
            throw new AccessDeniedException(SECRET);
        }
    }
}
