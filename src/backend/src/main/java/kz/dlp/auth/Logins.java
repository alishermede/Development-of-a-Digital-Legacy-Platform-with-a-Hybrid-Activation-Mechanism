package kz.dlp.auth;

import java.time.Instant;
import java.util.UUID;
import kz.dlp.contract.model.KdfParams;
import kz.dlp.contract.model.LoginRequest;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.RateLimiter;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Prelogin, login, the current session and logout. An unknown address, an unconfirmed registration and a wrong key
 * get the same answers and take the same time (NFR-SEC-13): prelogin derives a salt for an unknown address, and login
 * runs the slow hash in every case.
 */
@Service
class Logins {

    /** A new session: the owner and the values of the two cookies. */
    record Login(Owner owner, String sessionToken, String csrfToken) {
    }

    private final OwnerRepository owners;
    private final SessionRepository sessions;
    private final AuthKeyHasher hasher;
    private final FakeAnswers fake;
    private final RateLimiter limiter;
    private final SecurityClock clock;
    private final TransactionTemplate transaction;
    // Runs between the key check and the session; tests use it to change the key at exactly that point.
    private Runnable afterKeyCheck = () -> {
    };

    Logins(OwnerRepository owners, SessionRepository sessions, AuthKeyHasher hasher, FakeAnswers fake,
            RateLimiter limiter, SecurityClock clock, TransactionTemplate transaction) {
        this.owners = owners;
        this.sessions = sessions;
        this.hasher = hasher;
        this.fake = fake;
        this.limiter = limiter;
        this.clock = clock;
        this.transaction = transaction;
    }

    /** For tests only: something to run between the key check and the creation of the session. */
    void afterKeyCheck(Runnable hook) {
        this.afterKeyCheck = hook;
    }

    KdfParams prelogin(String typedEmail, String client) {
        limiter.acquire(AuthLimits.LOOKUP_CLIENT, client);
        String email = EmailAddresses.normalize(typedEmail);
        return owners.findByEmail(email).map(Owner::kdf).orElseGet(() -> Kdf.defaults(fake.salt(email)))
                .toContract();
    }

    Login login(LoginRequest request, String client) {
        String email = EmailAddresses.normalize(request.getEmail());
        byte[] authKey = Requests.key(request.getAuthKey(), "authKey");
        limiter.acquire(AuthLimits.LOGIN_CLIENT, client);
        limiter.acquire(AuthLimits.LOGIN_ACCOUNT, email);
        Owner owner = owners.findByEmail(email).orElse(null);
        if (!hasher.matches(authKey, owner == null ? null : owner.authKeyHash())) {
            throw ApiException.unauthenticated();
        }
        limiter.refund(AuthLimits.LOGIN_CLIENT, client);
        limiter.refund(AuthLimits.LOGIN_ACCOUNT, email);
        afterKeyCheck.run();
        Tokens.Issued session = Tokens.issue();
        Tokens.Issued csrf = Tokens.issue();
        transaction.executeWithoutResult(status -> {
            // The key was checked without a lock; a password change or recovery may have replaced it since.
            if (!owner.authKeyHash().equals(owners.lockAuthKeyHash(owner.id()))) {
                throw ApiException.unauthenticated();
            }
            Instant now = clock.now();
            sessions.deleteExpired(now);
            sessions.create(session.hash(), owner.id(), csrf.hash(), now, OwnerSessionAuthenticator.expiry(now, now));
            if (hasher.needsRehash(owner.authKeyHash())) {
                owners.replaceAuthKeyHash(owner.id(), hasher.hash(authKey));
            }
        });
        return new Login(owner, session.value(), csrf.value());
    }

    /** The owner of the current session; 401 if the account was deleted in the meantime. */
    Owner current(UUID ownerId) {
        return owners.findById(ownerId).orElseThrow(ApiException::unauthenticated);
    }

    /** Ends the session of the request, if it has a valid one. */
    void logout(byte @Nullable [] sessionHash) {
        if (sessionHash != null) {
            sessions.delete(sessionHash);
        }
    }
}
