package kz.dlp.shared.error;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Replaces the default Spring Boot error page, so that errors raised outside Spring MVC (for example by the servlet
 * container) have the same format. Reached only by an error dispatch; a direct request is denied by security.
 */
@RestController
class ProblemErrorController implements ErrorController {

    @RequestMapping("${server.error.path:/error}")
    ResponseEntity<ProblemDetail> error(HttpServletRequest request, HttpServletResponse response) {
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer code ? code : 500;
        // The contract has neither 400 nor 405 (see ApiExceptionHandler).
        if (status == 400) {
            status = 422;
        } else if (status == 405) {
            // TRACE, which Tomcat refuses before the application; its Allow header would list methods it guessed.
            status = 404;
            response.setHeader(HttpHeaders.ALLOW, null);
        }
        ProblemDetail problem = Problems.of(HttpStatusCode.valueOf(status), ProblemCodes.forStatus(status), null);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }
}
