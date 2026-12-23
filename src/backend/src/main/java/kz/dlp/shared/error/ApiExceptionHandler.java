package kz.dlp.shared.error;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every error into a problem detail with a {@code code}.
 *
 * <ul>
 *   <li>{@link ApiException} is returned as it is.</li>
 *   <li>Errors of Spring MVC get the generic code of their status. The contract has no 400: malformed or invalid
 *       input is 422 {@code INVALID}. It has no 405 either: a method that a path does not have is 404
 *       {@code NOT_FOUND}, like a path that does not exist.</li>
 *   <li>Generic errors get no {@code detail}, except the names of invalid fields, so that submitted values never
 *       appear in a response (contract, NFR-SEC-07).</li>
 *   <li>Anything unexpected is 500 {@code INTERNAL}; the exception is logged, the response says nothing more.</li>
 * </ul>
 *
 * Errors of the security filters reach this class through the {@code HandlerExceptionResolver}
 * (see {@code SecurityConfiguration}), and errors of the servlet container through {@code ProblemErrorController}.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final HttpStatusCode INVALID = HttpStatus.UNPROCESSABLE_CONTENT;

    @ExceptionHandler(AuthenticationException.class)
    @Nullable ResponseEntity<Object> unauthenticated(AuthenticationException ex, WebRequest request) {
        return handleExceptionInternal(ex, null, new HttpHeaders(), HttpStatus.UNAUTHORIZED, request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    @Nullable ResponseEntity<Object> forbidden(AccessDeniedException ex, WebRequest request) {
        return handleExceptionInternal(ex, null, new HttpHeaders(), HttpStatus.FORBIDDEN, request);
    }

    /** Method validation of path variables and headers (the generated interfaces are {@code @Validated}). */
    @ExceptionHandler(ConstraintViolationException.class)
    @Nullable ResponseEntity<Object> constraintViolation(ConstraintViolationException ex, WebRequest request) {
        return handleExceptionInternal(ex, null, new HttpHeaders(), INVALID, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHttpRequestMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        // Without the Allow header of a 405.
        return handleExceptionInternal(ex, null, new HttpHeaders(), HttpStatus.NOT_FOUND, request);
    }

    @ExceptionHandler(Exception.class)
    @Nullable ResponseEntity<Object> unexpected(Exception ex, WebRequest request) {
        log.error("Unexpected error", ex);
        return handleExceptionInternal(ex, null, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (ex instanceof ApiException api) {
            return super.handleExceptionInternal(ex, api.getBody(), headers, api.getStatusCode(), request);
        }
        HttpStatusCode status = statusCode.value() == 400 ? INVALID : statusCode;
        ProblemDetail problem = Problems.of(status, ProblemCodes.forStatus(status.value()),
                status.equals(INVALID) ? invalidDetail(ex) : null);
        return super.handleExceptionInternal(ex, problem, headers, status, request);
    }

    /** Names of the invalid fields or parameters, never their values. */
    private static String invalidDetail(Exception ex) {
        List<String> names = switch (ex) {
            case MethodArgumentNotValidException e -> e.getBindingResult().getFieldErrors().stream()
                    .map(error -> error.getField()).distinct().sorted().toList();
            case HandlerMethodValidationException e -> e.getParameterValidationResults().stream()
                    .map(ParameterValidationResult::getMethodParameter)
                    .map(parameter -> parameter.getParameterName())
                    .filter(name -> name != null).distinct().sorted().toList();
            case ConstraintViolationException e -> e.getConstraintViolations().stream()
                    .map(violation -> lastNode(violation.getPropertyPath())).distinct().sorted().toList();
            case MethodArgumentTypeMismatchException e -> List.of(e.getName());
            case MissingRequestHeaderException e -> List.of(e.getHeaderName());
            case MissingServletRequestParameterException e -> List.of(e.getParameterName());
            // Not readable JSON: the parser's path could repeat property names sent by the client.
            default -> List.of();
        };
        return names.isEmpty()
                ? "The request is malformed or a value is out of range."
                : "Invalid value: " + String.join(", ", names) + ".";
    }

    private static String lastNode(Path path) {
        String name = "request";
        for (Path.Node node : path) {
            if (node.getName() != null) {
                name = node.getName();
            }
        }
        return name;
    }
}
