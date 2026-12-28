package kz.dlp.shared.security;

import java.util.UUID;

/**
 * Checks the owner's authentication key again, for operations that need the master password once more, such as the
 * cancellation of an activation (FR-ACT-10). Implemented by the auth module with its rate limits; a wrong key gives
 * 401 and the session stays.
 */
public interface OwnerKeyCheck {

    void check(UUID ownerId, byte[] authKey);
}
