package kz.dlp.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

/**
 * The last rule of the API chain, for requests that no rule above it lists (contract, "Conventions").
 *
 * <ul>
 *   <li>A path that no operation has, or a method that the path does not have, goes on with or without a session,
 *       so that Spring MVC answers 404 {@code NOT_FOUND} ({@code ApiExceptionHandler} turns its 405 into 404).</li>
 *   <li>HEAD is decided by the rule for GET on the same path: allowed where GET is, with the same authentication.
 *       Spring MVC answers it like GET without a body, or 404 where the path has no GET.</li>
 *   <li>OPTIONS on a path that has operations needs what every one of them needs; Spring MVC then answers with an
 *       {@code Allow} header.</li>
 *   <li>Deny by default stays: an operation that exists but no rule lists is refused (401 without a session, 403
 *       with one), and so is a request this class cannot classify.</li>
 * </ul>
 *
 * The rules of the chain are known only after it is built, so they are handed over with {@link #useRules}; until
 * then everything is refused.
 */
final class UnmappedRequests implements AuthorizationManager<RequestAuthorizationContext> {

    /** The methods of the contract's operations; HEAD and OPTIONS are derived from them. */
    private static final List<String> OPERATION_METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE");

    private final RequestMappingHandlerMapping operations;
    private volatile @Nullable AuthorizationManager<HttpServletRequest> rules;

    UnmappedRequests(RequestMappingHandlerMapping operations) {
        this.operations = operations;
    }

    /** The authorization of the whole chain, this class included. */
    void useRules(AuthorizationManager<HttpServletRequest> rules) {
        this.rules = rules;
    }

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication,
            RequestAuthorizationContext context) {
        HttpServletRequest request = context.getRequest();
        return switch (request.getMethod()) {
            case "HEAD" -> decide(authentication, new Probe(request, "GET"));
            case "OPTIONS" -> options(authentication, request);
            default -> new AuthorizationDecision(!handled(new Probe(request, request.getMethod())));
        };
    }

    private AuthorizationResult options(Supplier<? extends Authentication> authentication,
            HttpServletRequest request) {
        for (String method : OPERATION_METHODS) {
            Probe probe = new Probe(request, method);
            if (handled(probe) && !decide(authentication, probe).isGranted()) {
                return new AuthorizationDecision(false);
            }
        }
        // Every operation of the path is allowed, or the path has none and Spring MVC answers 404.
        return new AuthorizationDecision(true);
    }

    /** What the rules of the chain say about the request with another method. */
    private AuthorizationResult decide(Supplier<? extends Authentication> authentication, Probe probe) {
        AuthorizationManager<HttpServletRequest> chain = rules;
        AuthorizationResult result = chain == null ? null : chain.authorize(authentication, probe);
        return result == null ? new AuthorizationDecision(false) : result;
    }

    /** Whether an operation has this path and method; true when unsure. */
    private boolean handled(Probe probe) {
        if (!ServletRequestPathUtils.hasParsedRequestPath(probe)) {
            ServletRequestPathUtils.parseAndCache(probe);
        }
        try {
            return operations.getHandler(probe) != null;
        } catch (HttpRequestMethodNotSupportedException otherMethod) {
            return false;
        } catch (Exception unsure) {
            // For example, a known path and method with a media type that the operation does not take.
            return true;
        }
    }

    /**
     * The request with another method, for questions only: what the handler mapping and the rules write into its
     * attributes stays here and never reaches the real request.
     */
    private static final class Probe extends HttpServletRequestWrapper {

        private final String method;
        private final Map<String, Object> attributes = new HashMap<>();
        private final Set<String> removed = new HashSet<>();

        Probe(HttpServletRequest request, String method) {
            super(request);
            this.method = method;
        }

        @Override
        public String getMethod() {
            return method;
        }

        @Override
        public @Nullable Object getAttribute(String name) {
            if (attributes.containsKey(name)) {
                return attributes.get(name);
            }
            return removed.contains(name) ? null : super.getAttribute(name);
        }

        @Override
        public Enumeration<String> getAttributeNames() {
            Set<String> names = new LinkedHashSet<>(Collections.list(super.getAttributeNames()));
            names.removeAll(removed);
            names.addAll(attributes.keySet());
            return Collections.enumeration(names);
        }

        @Override
        public void setAttribute(String name, @Nullable Object value) {
            if (value == null) {
                removeAttribute(name);
                return;
            }
            attributes.put(name, value);
            removed.remove(name);
        }

        @Override
        public void removeAttribute(String name) {
            attributes.remove(name);
            removed.add(name);
        }
    }
}
