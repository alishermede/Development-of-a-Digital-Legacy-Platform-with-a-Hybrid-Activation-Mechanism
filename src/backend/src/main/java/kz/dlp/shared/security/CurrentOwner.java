package kz.dlp.shared.security;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** The owner of the current request, on paths that require an owner session. */
public final class CurrentOwner {

    private CurrentOwner() {
    }

    /** The owner ID; fails if the request has no owner session, which the filter chain does not let happen. */
    public static UUID id() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof OwnerAuthentication owner) {
            return owner.getPrincipal();
        }
        throw new IllegalStateException("The request has no owner session");
    }
}
