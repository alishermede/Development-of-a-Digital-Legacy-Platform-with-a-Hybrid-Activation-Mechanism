package kz.dlp.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;

/**
 * Finds who sends a request, for example the owner of a session cookie. Modules provide implementations as beans;
 * the API filter chain asks each of them before authorization.
 *
 * <p>An implementation returns {@code null} when the request carries none of its credentials or they are not valid:
 * the request then stays anonymous and a closed path answers 401. It may throw
 * {@link kz.dlp.shared.error.ApiException} for a request it must refuse outright, for example 403 {@code CSRF}.
 */
public interface RequestAuthenticator {

    @Nullable Authentication authenticate(HttpServletRequest request);
}
