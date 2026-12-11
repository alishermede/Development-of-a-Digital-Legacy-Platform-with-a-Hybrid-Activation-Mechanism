package kz.dlp.shared.demo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates a request with the right {@code X-DL-Demo-Token} as the demo operator ({@code ROLE_DEMO}).
 * A missing or wrong token leaves the request anonymous, and the filter chain answers 401.
 * Created only inside the demo filter chain; it is not a bean, so it is not registered for other requests.
 */
final class DemoTokenFilter extends OncePerRequestFilter {

    static final String HEADER = "X-DL-Demo-Token";
    static final String ROLE = "DEMO";

    private static final List<GrantedAuthority> AUTHORITIES = AuthorityUtils.createAuthorityList("ROLE_" + ROLE);

    private final DemoToken token;
    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    DemoTokenFilter(DemoToken token) {
        this.token = token;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (token.matches(request.getHeader(HEADER))) {
            SecurityContext context = contexts.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("demo", null, AUTHORITIES));
            contexts.setContext(context);
        }
        chain.doFilter(request, response);
    }
}
