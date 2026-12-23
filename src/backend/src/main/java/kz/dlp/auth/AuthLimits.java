package kz.dlp.auth;

import java.time.Duration;
import kz.dlp.shared.security.RateLimiter.Limit;

/**
 * Rate limits of the auth operations (NFR-SEC-05: more than 10 failed attempts a minute from one account or one
 * client address are blocked). Login, recovery and the checks of the current key count only failures; operations
 * that answer the same for every address count every request, because nobody can tell their success from a failure.
 */
final class AuthLimits {

    private static final Duration MINUTE = Duration.ofMinutes(1);

    /** Login and the key checks before a password change or account deletion: failures per address and per owner. */
    static final Limit LOGIN_ACCOUNT = new Limit("login-account", 10, MINUTE);
    static final Limit LOGIN_CLIENT = new Limit("login-client", 10, MINUTE);
    static final Limit RECOVERY_ACCOUNT = new Limit("recovery-account", 10, MINUTE);
    static final Limit RECOVERY_CLIENT = new Limit("recovery-client", 10, MINUTE);
    static final Limit CONFIRM_CLIENT = new Limit("confirm-client", 10, MINUTE);

    /** Prelogin and recovery start: every request, per client address. */
    static final Limit LOOKUP_CLIENT = new Limit("lookup-client", 30, MINUTE);

    /** Registration and resend send emails: every request, per client address and per address in the request. */
    static final Limit MAIL_CLIENT = new Limit("mail-client", 10, MINUTE);
    static final Limit MAIL_ACCOUNT = new Limit("mail-account", 3, Duration.ofMinutes(10));

    private AuthLimits() {
    }
}
