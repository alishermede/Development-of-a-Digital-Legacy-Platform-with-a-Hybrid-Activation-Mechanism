package kz.dlp.shared.error;

import org.jspecify.annotations.Nullable;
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

    public static ApiException invalid(String detail) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ProblemCodes.INVALID, detail);
    }

    public String code() {
        return code;
    }
}
