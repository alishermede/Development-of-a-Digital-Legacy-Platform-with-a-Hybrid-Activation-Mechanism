package kz.dlp.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import kz.dlp.shared.security.OwnerAuthentication;
import kz.dlp.shared.security.RequestAuthenticator;
import kz.dlp.shared.security.WebOrigins;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Finds the owner of a request by the {@code DL_SESSION} cookie and enforces the session rules of the contract
 * (NFR-SEC-12): a session ends 30 minutes after its last request and at most 12 hours after login, by the real clock.
 * Every request with a valid session moves the end of the 30 minutes.
 *
 * <p>A POST, PUT, PATCH or DELETE with a session must carry the CSRF token of that session in {@code X-DL-CSRF};
 * otherwise it gets 403 {@code CSRF}. The auth operations without a session (login, registration, recovery) do not
 * look at the cookie at all, so a stale cookie never stops a login; they require an {@code Origin} of the web
 * application instead, or get 403 {@code FORBIDDEN} before the body is read.
 */
@Component
class OwnerSessionAuthenticator implements RequestAuthenticator {

    static final Duration IDLE = Duration.ofMinutes(30);
    static final Duration MAX = Duration.ofHours(12);
    /** Request attribute with the SHA-256 of the session cookie, for logout and password change. */
    static final String TOKEN_HASH = OwnerSessionAuthenticator.class.getName() + ".tokenHash";

    private static final Set<String> WITHOUT_SESSION = Set.of(
            "/api/v1/auth/prelogin", "/api/v1/auth/register", "/api/v1/auth/confirm-email",
            "/api/v1/auth/confirm-email/resend", "/api/v1/auth/login", "/api/v1/auth/recovery/start",
            "/api/v1/auth/recovery/complete");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final String MINI_APP = "/api/v1/mini/";
    private static final String CHECK_IN_PAGE = "/api/v1/checkins/";

    private final SessionRepository sessions;
    private final WebOrigins origins;
    private final SecurityClock clock;

    OwnerSessionAuthenticator(SessionRepository sessions, WebOrigins origins, SecurityClock clock) {
        this.sessions = sessions;
        this.origins = origins;
        this.clock = clock;
    }

    @Override
    public @Nullable Authentication authenticate(HttpServletRequest request) {
        String path = path(request);
        // The Mini App proves a Telegram user, never an owner: a session cookie that the same browser happens to
        // send there is ignored, so it cannot turn a Mini App request into a CSRF refusal.
        if (path.startsWith(MINI_APP)) {
            return null;
        }
        // The check-in page of the SMS link works without login (FR-ACT-16), also in a browser that has the
        // owner's session; like the auth operations without a session it needs the Origin of the web application.
        if (WITHOUT_SESSION.contains(path) || path.startsWith(CHECK_IN_PAGE)) {
            if ("POST".equals(request.getMethod())) {
                origins.requireAllowed(request);
            }
            return null;
        }
        byte[] tokenHash = Tokens.hash(SessionCookies.sessionToken(request));
        if (tokenHash == null) {
            return null;
        }
        Instant now = clock.now();
        SessionRepository.Session session = sessions.findValid(tokenHash, now).orElse(null);
        if (session == null) {
            return null;
        }
        if (!SAFE_METHODS.contains(request.getMethod())) {
            byte[] csrfHash = Tokens.hash(request.getHeader(SessionCookies.CSRF_HEADER));
            if (csrfHash == null || !MessageDigest.isEqual(csrfHash, session.csrfHash())) {
                throw ApiException.forbidden(ProblemCodes.CSRF);
            }
        }
        sessions.extend(tokenHash, expiry(session.createdAt(), now));
        request.setAttribute(TOKEN_HASH, tokenHash);
        return new OwnerAuthentication(session.ownerId());
    }

    // The decoded, normalised path that Spring Security and Spring MVC match, not the raw URI: a request to
    // /api/v1/auth/%6Cogin reaches login, so it must be checked as login.
    private static String path(HttpServletRequest request) {
        String pathInfo = request.getPathInfo();
        return request.getServletPath() + (pathInfo == null ? "" : pathInfo);
    }

    /** The end of a session after a request at {@code now}. */
    static Instant expiry(Instant createdAt, Instant now) {
        Instant idle = now.plus(IDLE);
        Instant max = createdAt.plus(MAX);
        return idle.isBefore(max) ? idle : max;
    }
}
