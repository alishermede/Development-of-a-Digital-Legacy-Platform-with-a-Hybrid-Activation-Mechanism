package kz.dlp.shared.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** The Telegram user of the current request, on the Mini App paths. */
public final class CurrentTelegramUser {

    private CurrentTelegramUser() {
    }

    /** Fails if the request has no verified {@code initData}, which the filter chain does not let happen. */
    public static TelegramAuthentication get() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof TelegramAuthentication telegram) {
            return telegram;
        }
        throw new IllegalStateException("The request has no verified initData");
    }
}
