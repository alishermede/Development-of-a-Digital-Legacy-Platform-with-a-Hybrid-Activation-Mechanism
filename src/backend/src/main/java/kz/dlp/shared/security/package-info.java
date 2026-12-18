/**
 * Spring Security: one deny-by-default filter chain for the API and the settings every chain shares
 * ({@link kz.dlp.shared.security.ApiSecurity}). Other modules use the parts that are public here: they authenticate
 * requests through {@link kz.dlp.shared.security.RequestAuthenticator}, read the owner of a request with
 * {@link kz.dlp.shared.security.CurrentOwner}, check the {@code Origin} of session-less requests with
 * {@link kz.dlp.shared.security.WebOrigins} and limit attempts with {@link kz.dlp.shared.security.RateLimiter}.
 */
@NamedInterface("security")
package kz.dlp.shared.security;

import org.springframework.modulith.NamedInterface;
