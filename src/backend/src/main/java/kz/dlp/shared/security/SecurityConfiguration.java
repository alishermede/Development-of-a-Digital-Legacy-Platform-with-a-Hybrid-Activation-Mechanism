package kz.dlp.shared.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Deny by default: a path is open only if it is listed here, with the security scheme the contract gives it. Each
 * task opens the paths it implements.
 *
 * <ul>
 *   <li>Open to anyone: the health check, and the auth operations without a session (contract: {@code security:
 *       []}). The auth module checks their {@code Origin} and rate limits. Logout is open too: it ends the session
 *       if there is one and clears the cookies in any case, so an expired session can still log out.</li>
 *   <li>Owner session ({@code ownerSession}): the owner's own operations. The session and its CSRF token are
 *       checked by a {@link RequestAuthenticator} of the auth module.</li>
 *   <li>Telegram {@code initData} ({@code telegramInitData}): the Mini App operations. The signature and age of
 *       {@code initData} are checked by a {@link RequestAuthenticator} of the telegram module.</li>
 *   <li>The business clock of the demo profile ({@code /dev/clock}) is never served on this port: 401 or 403,
 *       with or without the profile, so the public address does not tell whether the profile is on.</li>
 *   <li>Everything else is decided by {@link UnmappedRequests}: a path or method that no operation has goes on to
 *       the 404 of Spring MVC, HEAD and OPTIONS follow the rules of the path, and an operation that no rule lists
 *       is refused: 401 {@code UNAUTHENTICATED} without a session, 403 {@code FORBIDDEN} with one.</li>
 * </ul>
 *
 * The error dispatch is allowed because it only writes the status and code of an error that has already happened
 * ({@code ProblemErrorController}); a direct request to the error path is denied.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    /** The methods that {@code StrictHttpFirewall} lets through by default. */
    private static final Set<String> FIREWALL_METHODS =
            Set.of("GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE");

    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    SecurityFilterChain apiFilterChain(HttpSecurity http, ApiSecurity api, List<RequestAuthenticator> authenticators,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver,
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping operations) throws Exception {
        UnmappedRequests unmapped = new UnmappedRequests(operations);
        DefaultSecurityFilterChain chain = api.defaults(http)
                .addFilterBefore(new AuthenticatorFilter(authenticators, resolver), AuthorizationFilter.class)
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/health").permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/prelogin",
                                "/api/v1/auth/register",
                                "/api/v1/auth/confirm-email",
                                "/api/v1/auth/confirm-email/resend",
                                "/api/v1/auth/login",
                                "/api/v1/auth/recovery/start",
                                "/api/v1/auth/recovery/complete",
                                "/api/v1/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/session").hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/auth/password").hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/account").hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/account").hasRole(OwnerAuthentication.ROLE)
                        // Capsules, persons and activation settings (DIP-39).
                        .requestMatchers(HttpMethod.GET, "/api/v1/capsules", "/api/v1/capsules/*",
                                "/api/v1/capsules/*/content", "/api/v1/persons", "/api/v1/activation/settings")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/capsules", "/api/v1/persons",
                                "/api/v1/persons/*/resend", "/api/v1/persons/*/verify-key")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/capsules/*/content", "/api/v1/capsules/*/shares",
                                "/api/v1/activation/settings")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/capsules/*", "/api/v1/persons/*")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/capsules/*", "/api/v1/persons/*")
                        .hasRole(OwnerAuthentication.ROLE)
                        // The activation process (DIP-43).
                        .requestMatchers(HttpMethod.GET, "/api/v1/activation", "/api/v1/activation/history")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/activation/arm", "/api/v1/activation/check-in",
                                "/api/v1/activation/cancel")
                        .hasRole(OwnerAuthentication.ROLE)
                        // The check-in page of the SMS link opens without login (FR-ACT-16).
                        .requestMatchers(HttpMethod.GET, "/api/v1/checkins/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/checkins/*/answer").permitAll()
                        // The owner's channels for check-ins (DIP-43).
                        .requestMatchers(HttpMethod.POST, "/api/v1/account/telegram-link", "/api/v1/account/phone/verify")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/account/telegram-link", "/api/v1/account/phone")
                        .hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/account/phone")
                        .hasRole(OwnerAuthentication.ROLE)
                        // The owner's clock (contract v0.9.0): its controller exists only in the demo profile, so
                        // without the profile an owner gets 404 and anyone else 401, although a path that
                        // no operation has is otherwise 404 for everyone.
                        .requestMatchers(HttpMethod.GET, "/api/v1/dev/owner-clock").hasRole(OwnerAuthentication.ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/dev/owner-clock/advance",
                                "/api/v1/dev/owner-clock/next-event")
                        .hasRole(OwnerAuthentication.ROLE)
                        // Invitations in the Mini App (DIP-41).
                        .requestMatchers(HttpMethod.POST, "/api/v1/mini/file-exports")
                        .hasRole(TelegramAuthentication.ROLE)
                        // Opaque ciphertext only, one read, five real minutes; token is the capability.
                        .requestMatchers(HttpMethod.GET, "/api/v1/mini/file-exports/*").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/v1/mini/file-exports/*").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/mini/file-exports/*").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/mini/me", "/api/v1/mini/invitations/*")
                        .hasRole(TelegramAuthentication.ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/mini/invitations/*/accept",
                                "/api/v1/mini/invitations/*/decline")
                        .hasRole(TelegramAuthentication.ROLE)
                        // The person's key and roles in the Mini App (DIP-42).
                        .requestMatchers(HttpMethod.GET, "/api/v1/mini/key-check", "/api/v1/mini/capsules")
                        .hasRole(TelegramAuthentication.ROLE)
                        // Confirmations and the recipients' capsules (DIP-43).
                        .requestMatchers(HttpMethod.GET, "/api/v1/mini/confirmations/*", "/api/v1/mini/capsules/*",
                                "/api/v1/mini/capsules/*/content")
                        .hasRole(TelegramAuthentication.ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/mini/confirmations/*",
                                "/api/v1/mini/owners/*/report-event",
                                "/api/v1/mini/capsules/*/invalid-shares")
                        .hasRole(TelegramAuthentication.ROLE)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/mini/confirmations/*")
                        .hasRole(TelegramAuthentication.ROLE)
                        .requestMatchers(HttpMethod.POST, "/api/v1/mini/key-check", "/api/v1/mini/key/lost",
                                "/api/v1/mini/owners/*/decline-role")
                        .hasRole(TelegramAuthentication.ROLE)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/mini/key")
                        .hasRole(TelegramAuthentication.ROLE)
                        .requestMatchers("/api/v1/dev/clock", "/api/v1/dev/clock/**").denyAll()
                        .anyRequest().access(unmapped))
                .build();
        unmapped.useRules(rules(chain));
        return chain;
    }

    /**
     * The firewall of Spring Security refuses a method outside GET, HEAD, OPTIONS, POST, PUT, PATCH and DELETE
     * before any rule. Such a method is not in the contract, so it is 404 like any other; a request refused for
     * another reason (for example a semicolon in the path) stays 400, which the error page turns into 422.
     */
    @Bean
    RequestRejectedHandler requestRejectedHandler() {
        return (request, response, rejected) -> response.sendError(FIREWALL_METHODS.contains(request.getMethod())
                ? HttpServletResponse.SC_BAD_REQUEST
                : HttpServletResponse.SC_NOT_FOUND);
    }

    private static AuthorizationManager<HttpServletRequest> rules(DefaultSecurityFilterChain chain) {
        return chain.getFilters().stream()
                .filter(AuthorizationFilter.class::isInstance)
                .map(filter -> ((AuthorizationFilter) filter).getAuthorizationManager())
                .findFirst().orElseThrow();
    }
}
