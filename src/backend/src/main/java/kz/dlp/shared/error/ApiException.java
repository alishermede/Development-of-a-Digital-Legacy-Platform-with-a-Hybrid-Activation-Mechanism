package kz.dlp.shared.error;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * An error that the API returns as it is: status, code and an optional detail for people.
 * The detail must never contain values submitted by the client or data of other owners.
 */
public class ApiException extends ErrorResponseException {

    private final String code;

    public ApiException(HttpStatus status, String code, @Nullable String detail) {
        super(status, Problems.of(status, code, detail), null);
        this.code = code;
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ProblemCodes.NOT_FOUND, null);
    }

    public static ApiException gone() {
        return new ApiException(HttpStatus.GONE, ProblemCodes.GONE, null);
    }

    public static ApiException unauthenticated() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ProblemCodes.UNAUTHENTICATED, null);
    }

    public static ApiException forbidden(String code) {
        return new ApiException(HttpStatus.FORBIDDEN, code, null);
    }

    /** 409 with a code of the operation, such as {@code STALE_VERSION}. */
    public static ApiException conflict(String code, @Nullable String detail) {
        return new ApiException(HttpStatus.CONFLICT, code, detail);
    }

    /** 429 with {@code Retry-After} in whole seconds, at least 1 (NFR-SEC-05). */
    public static ApiException rateLimited(Duration retryAfter) {
        ApiException ex = new ApiException(HttpStatus.TOO_MANY_REQUESTS, ProblemCodes.RATE_LIMITED, null);
        long seconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
        ex.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
        return ex;
    }

    public static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ProblemCodes.INVALID, detail);
    }

    public String code() {
        return code;
    }
}
