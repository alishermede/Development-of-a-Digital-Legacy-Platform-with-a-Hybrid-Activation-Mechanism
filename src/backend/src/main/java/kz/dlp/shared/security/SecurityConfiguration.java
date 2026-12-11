package kz.dlp.shared.security;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Deny by default: a path is open only if it is listed here. Today that is the health check; each later step opens
 * the paths it implements, with the security scheme the contract gives them.
 *
 * <p>Any other request, including a path that does not exist, gets 401 {@code UNAUTHENTICATED}, so the answer does
 * not show which paths exist. The error dispatch is allowed because it only writes the status and code of an error
 * that has already happened ({@code ProblemErrorController}); a direct request to the error path is denied.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    SecurityFilterChain apiFilterChain(HttpSecurity http, ApiSecurity api) throws Exception {
        return api.defaults(http)
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/health").permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
