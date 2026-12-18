package kz.dlp.shared.error;

import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/** Problem details in the contract's shape: {@code type}, {@code title}, {@code status} and {@code code}. */
final class Problems {

    /**
     * The RFC 9457 type for "no more than the status". Spring Framework 7 no longer sets it by default, and the
     * contract requires the field.
     */
    static final URI BLANK = URI.create("about:blank");

    private Problems() {
    }

    static ProblemDetail of(HttpStatusCode status, String code, @Nullable String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(BLANK);
        problem.setProperty("code", code);
        return problem;
    }
}
