package kz.dlp.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseCookie;

/**
 * The two cookies of an owner session (contract, "Authentication"). Both are {@code Secure} and
 * {@code SameSite=Strict}, and live as long as the browser: the server decides when a session ends.
 *
 * <ul>
 *   <li>{@code DL_SESSION}: {@code HttpOnly}, sent only to the API.</li>
 *   <li>{@code DL_CSRF}: readable by the web application, which copies it into the header {@code X-DL-CSRF}.</li>
 * </ul>
 */
final class SessionCookies {

    static final String SESSION = "DL_SESSION";
    static final String CSRF = "DL_CSRF";
    static final String CSRF_HEADER = "X-DL-CSRF";
    private static final String SESSION_PATH = "/api/v1";
    private static final String CSRF_PATH = "/";

    private SessionCookies() {
    }

    static String session(String token) {
        return cookie(SESSION, token, SESSION_PATH, true, null);
    }

    static String csrf(String token) {
        return cookie(CSRF, token, CSRF_PATH, false, null);
    }

    static String clearSession() {
        return cookie(SESSION, "", SESSION_PATH, true, Duration.ZERO);
    }

    static String clearCsrf() {
        return cookie(CSRF, "", CSRF_PATH, false, Duration.ZERO);
    }

    static @Nullable String sessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (SESSION.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private static String cookie(String name, String value, String path, boolean httpOnly, @Nullable Duration maxAge) {
        ResponseCookie.ResponseCookieBuilder cookie = ResponseCookie.from(name, value)
                .path(path).secure(true).httpOnly(httpOnly).sameSite("Strict");
        if (maxAge != null) {
            cookie.maxAge(maxAge);
        }
        return cookie.build().toString();
    }
}
