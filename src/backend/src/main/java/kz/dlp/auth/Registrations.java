package kz.dlp.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import kz.dlp.contract.model.RegisterRequest;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.RateLimiter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registration with email confirmation (FR-OWN-01): {@code register} stores a pending registration for 24 hours of
 * the real clock and sends a link; {@code confirm-email} turns it into an account. The answers are the same whether
 * or not the address has an account (NFR-SEC-13): both slow hashes are computed in every case, and an existing owner
 * gets an email instead of a link.
 */
@Service
class Registrations {

    static final Duration LIFETIME = Duration.ofHours(24);

    private final OwnerRepository owners;
    private final AuthKeyHasher hasher;
    private final AuthEmails emails;
    private final RateLimiter limiter;
    private final SecurityClock clock;
    private final TransactionTemplate transaction;

    Registrations(OwnerRepository owners, AuthKeyHasher hasher, AuthEmails emails, RateLimiter limiter,
            SecurityClock clock, TransactionTemplate transaction) {
        this.owners = owners;
        this.hasher = hasher;
        this.emails = emails;
        this.limiter = limiter;
        this.clock = clock;
        this.transaction = transaction;
    }

    void register(RegisterRequest request, String client) {
        limiter.acquire(AuthLimits.MAIL_CLIENT, client);
        String email = EmailAddresses.normalize(request.getEmail());
        UUID ownerId = Requests.ownerId(request.getOwnerId());
        Kdf kdf = Kdf.from(request.getKdf());
        byte[] authKey = Requests.key(request.getAuthKey(), "authKey");
        byte[] recoveryAuthKey = Requests.key(request.getRecoveryAuthKey(), "recoveryAuthKey");
        byte[] publicKey = Requests.key(request.getPublicKey(), "publicKey");
        byte[] encryptedAccountKey = Requests.wrappedKey(request.getEncryptedAccountKey(), "encryptedAccountKey");
        byte[] encryptedByRecoveryKey = Requests.wrappedKey(request.getEncryptedAccountKeyByRecoveryKey(),
                "encryptedAccountKeyByRecoveryKey");
        byte[] encryptedPrivateKey = Requests.wrappedKey(request.getEncryptedPrivateKey(), "encryptedPrivateKey");
        String timeZone = Requests.timeZone(request.getTimeZone());
        String language = request.getLanguage() == null ? "ru" : request.getLanguage().getValue();
        // Counted only for a valid request: only those send an email.
        limiter.acquire(AuthLimits.MAIL_ACCOUNT, email);
        Owner registration = new Owner(ownerId, email, kdf, hasher.hash(authKey), hasher.hash(recoveryAuthKey),
                publicKey, encryptedAccountKey, encryptedByRecoveryKey, encryptedPrivateKey, language, timeZone, null);
        transaction.executeWithoutResult(status -> {
            Instant now = clock.now();
            owners.deleteExpiredRegistrations(now);
            owners.findByEmail(email).ifPresentOrElse(
                    owner -> emails.registrationAttempt(email, owner.language()),
                    () -> {
                        Tokens.Issued token = Tokens.issue();
                        owners.saveRegistration(registration, token.hash(), now, now.plus(LIFETIME));
                        emails.confirmation(email, language, token.value());
                    });
        });
    }

    /** Creates the account; 410 {@code GONE} for a link that is used, expired or replaced, or cannot become one. */
    void confirm(String token, String client) {
        limiter.acquire(AuthLimits.CONFIRM_CLIENT, client);
        byte[] tokenHash = Tokens.hash(token);
        if (tokenHash == null) {
            throw ApiException.gone();
        }
        Boolean created = transaction.execute(status -> {
            Instant now = clock.now();
            return owners.lockRegistrationByToken(tokenHash, now).map(registration -> {
                // The registration is used up even when the address or the owner ID got an account in the meantime.
                owners.deleteRegistration(registration.email());
                return owners.create(registration, now);
            }).orElse(false);
        });
        if (!Boolean.TRUE.equals(created)) {
            throw ApiException.gone();
        }
        limiter.refund(AuthLimits.CONFIRM_CLIENT, client);
    }

    /** A new link for a pending registration; nothing for any other address, with the same answer. */
    void resend(String typedEmail, String client) {
        limiter.acquire(AuthLimits.MAIL_CLIENT, client);
        String email = EmailAddresses.normalize(typedEmail);
        limiter.acquire(AuthLimits.MAIL_ACCOUNT, email);
        transaction.executeWithoutResult(status -> {
            Instant now = clock.now();
            Tokens.Issued token = Tokens.issue();
            owners.replaceRegistrationToken(email, token.hash(), now)
                    .ifPresent(language -> emails.confirmation(email, language, token.value()));
        });
    }
}
