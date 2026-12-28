package kz.dlp.shared.security;

import java.util.List;
import java.util.UUID;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** An owner logged in with a session; the principal is the owner ID. */
public final class OwnerAuthentication extends AbstractAuthenticationToken {

    /** The role that the owner's paths require. */
    public static final String ROLE = "OWNER";

    private final UUID ownerId;

    public OwnerAuthentication(UUID ownerId) {
        super(List.of(new SimpleGrantedAuthority("ROLE_" + ROLE)));
        this.ownerId = ownerId;
        setAuthenticated(true);
    }

    @Override
    public UUID getPrincipal() {
        return ownerId;
    }

    /** Owner sessions are proven by a cookie that is not kept in the authentication. */
    @Override
    public Object getCredentials() {
        return "";
    }
}
