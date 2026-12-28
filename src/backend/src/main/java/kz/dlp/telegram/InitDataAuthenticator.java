package kz.dlp.telegram;

import jakarta.servlet.http.HttpServletRequest;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.security.RequestAuthenticator;
import kz.dlp.shared.security.TelegramAuthentication;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Finds the Telegram user of a Mini App request by the raw {@code initData} in {@code X-Telegram-Init-Data} (contract,
 * "Authentication"). Only the Mini App paths look at the header; invalid or old initData leaves the request
 * anonymous, so it gets 401.
 */
@Component
class InitDataAuthenticator implements RequestAuthenticator {

    static final String HEADER = "X-Telegram-Init-Data";
    private static final String MINI_APP = "/api/v1/mini/";

    private final InitDataVerifier verifier;
    private final SecurityClock clock;

    InitDataAuthenticator(InitDataVerifier verifier, SecurityClock clock) {
        this.verifier = verifier;
        this.clock = clock;
    }

    @Override
    public @Nullable Authentication authenticate(HttpServletRequest request) {
        String pathInfo = request.getPathInfo();
        String path = request.getServletPath() + (pathInfo == null ? "" : pathInfo);
        if (!path.startsWith(MINI_APP)) {
            return null;
        }
        return verifier.verify(request.getHeader(HEADER), clock.now())
                .map(user -> new TelegramAuthentication(user.id(), user.languageCode()))
                .orElse(null);
    }
}
