package kz.dlp.shared.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Settings that every security filter chain of the API shares.
 *
 * <ul>
 *   <li>No HTTP session: nothing is kept between requests until owner sessions are built (DIP-38), so the server
 *       sets no cookie.</li>
 *   <li>The CSRF protection of Spring Security is off. No endpoint accepts cookies yet; the contract's own scheme
 *       ({@code DL_CSRF} bound to the session, header {@code X-DL-CSRF}) comes with owner sessions.</li>
 *   <li>No request cache, login page or logout endpoint: this is an API, not a web page.</li>
 *   <li>401 and 403 are written by {@link SecurityProblems}, in the same problem format as every other error.</li>
 * </ul>
 *
 * Default security headers stay on.
 */
@Component
public class ApiSecurity {

    private final SecurityProblems problems;

    ApiSecurity(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) {
        this.problems = new SecurityProblems(resolver);
    }

    public HttpSecurity defaults(HttpSecurity http) throws Exception {
        return http
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(problems)
                        .accessDeniedHandler(problems));
    }
}
