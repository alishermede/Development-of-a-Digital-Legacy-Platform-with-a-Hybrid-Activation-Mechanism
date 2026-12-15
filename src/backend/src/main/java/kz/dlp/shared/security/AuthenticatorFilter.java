package kz.dlp.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import kz.dlp.shared.error.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Asks every {@link RequestAuthenticator} who sends the request; the first answer becomes the authentication of
 * the request. An {@link ApiException} from an authenticator is written in the problem format and ends the request.
 */
final class AuthenticatorFilter extends OncePerRequestFilter {

    private final List<RequestAuthenticator> authenticators;
    private final HandlerExceptionResolver resolver;
    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    AuthenticatorFilter(List<RequestAuthenticator> authenticators, HandlerExceptionResolver resolver) {
        this.authenticators = List.copyOf(authenticators);
        this.resolver = resolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            for (RequestAuthenticator authenticator : authenticators) {
                Authentication authentication = authenticator.authenticate(request);
                if (authentication != null) {
                    SecurityContext context = contexts.createEmptyContext();
                    context.setAuthentication(authentication);
                    contexts.setContext(context);
                    break;
                }
            }
        } catch (ApiException refused) {
            resolver.resolveException(request, response, null, refused);
            return;
        }
        chain.doFilter(request, response);
    }
}
