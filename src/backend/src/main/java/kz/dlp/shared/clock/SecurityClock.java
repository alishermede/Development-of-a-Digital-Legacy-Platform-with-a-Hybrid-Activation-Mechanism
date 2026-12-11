package kz.dlp.shared.clock;

import java.time.Clock;
import java.time.Instant;

/**
 * Real time for security decisions: Mini App {@code auth_date}, sessions and CSRF tokens, invitation and check-in
 * token expiry, key-check challenges, {@code issuedAt} of confirmations, upload expiry and rate limits.
 * Never accelerated, in any profile.
 */
public interface SecurityClock {

    Instant now();

    /** The same time as a {@link Clock} in UTC, for APIs that take one. */
    Clock clock();
}
