package kz.dlp.shared.security;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * A Telegram user of the Mini App, proven by {@code initData} that Telegram signed with the bot's token (NFR-SEC-09).
 * The principal is the numeric Telegram user ID, which is never shown to owners and never used as a person ID.
 */
public final class TelegramAuthentication extends AbstractAuthenticationToken {

    /** The role that the Mini App paths require. */
    public static final String ROLE = "TELEGRAM";

    private final long userId;
    private final @Nullable String languageCode;

    public TelegramAuthentication(long userId, @Nullable String languageCode) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + ROLE)));
        this.userId = userId;
        this.languageCode = languageCode;
        setAuthenticated(true);
    }

    @Override
    public Long getPrincipal() {
        return userId;
    }

    /** The language of the Telegram app, as {@code initData} gives it; may be absent. */
    public @Nullable String languageCode() {
        return languageCode;
    }

    /** The proof is the signed {@code initData} of the request, which is not kept. */
    @Override
    public Object getCredentials() {
        return "";
    }
}
