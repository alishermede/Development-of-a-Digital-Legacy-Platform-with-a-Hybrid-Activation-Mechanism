package kz.dlp.auth;

import java.util.UUID;
import kz.dlp.contract.model.PasswordChange;
import kz.dlp.contract.model.RecoveryComplete;
import kz.dlp.contract.model.RecoveryStartResponse;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.OwnerKeyCheck;
import kz.dlp.shared.security.RateLimiter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What changes the keys of an account or removes it: a password change and account deletion check the current
 * authentication key again, and recovery checks the key derived from the recovery key (FR-CRY-09). The account key,
 * the key pair and the capsules never change here; only the wrapped account key and the hash of the authentication
 * key do.
 */
@Service
class Credentials implements OwnerKeyCheck {

    private final OwnerRepository owners;
    private final SessionRepository sessions;
    private final AuthKeyHasher hasher;
    private final FakeAnswers fake;
    private final RateLimiter limiter;
    private final TransactionTemplate transaction;

    Credentials(OwnerRepository owners, SessionRepository sessions, AuthKeyHasher hasher, FakeAnswers fake,
            RateLimiter limiter, TransactionTemplate transaction) {
        this.owners = owners;
        this.sessions = sessions;
        this.hasher = hasher;
        this.fake = fake;
        this.limiter = limiter;
        this.transaction = transaction;
    }

    /**
     * Sets a new master password. The other sessions of the owner end; this one stays with a new CSRF token, which is
     * returned.
     */
    String changePassword(UUID ownerId, byte[] sessionHash, PasswordChange request) {
        Owner owner = checkCurrentKey(ownerId, request.getCurrentAuthKey());
        Kdf kdf = Kdf.from(request.getKdf());
        String authKeyHash = hasher.hash(Requests.key(request.getAuthKey(), "authKey"));
        byte[] encryptedAccountKey = Requests.wrappedKey(request.getEncryptedAccountKey(), "encryptedAccountKey");
        Tokens.Issued csrf = Tokens.issue();
        transaction.executeWithoutResult(status -> {
            owners.lockAuthKeyHash(owner.id());
            owners.changePassword(owner.id(), kdf, authKeyHash, encryptedAccountKey);
            sessions.deleteOthersOf(owner.id(), sessionHash);
            sessions.replaceCsrf(sessionHash, csrf.hash());
        });
        return csrf.value();
    }

    /** Deletes the account with its sessions (FR-OWN-11). */
    void deleteAccount(UUID ownerId, byte[] authKey) {
        Owner owner = checkCurrentKey(ownerId, authKey);
        owners.delete(owner.id());
    }

    /** The owner ID and the account key wrapped with the recovery key, or values of the same shape for any address. */
    RecoveryStartResponse startRecovery(String typedEmail, String client) {
        limiter.acquire(AuthLimits.LOOKUP_CLIENT, client);
        String email = EmailAddresses.normalize(typedEmail);
        return owners.findByEmail(email)
                .map(owner -> new RecoveryStartResponse(owner.id(), owner.encryptedAccountKeyByRecoveryKey()))
                .orElseGet(() -> new RecoveryStartResponse(fake.ownerId(email), fake.wrappedAccountKey(email)));
    }

    /** Sets a new master password with the recovery key; all sessions of the owner end. */
    void completeRecovery(RecoveryComplete request, String client) {
        String email = EmailAddresses.normalize(request.getEmail());
        byte[] recoveryAuthKey = Requests.key(request.getRecoveryAuthKey(), "recoveryAuthKey");
        Kdf kdf = Kdf.from(request.getKdf());
        byte[] authKey = Requests.key(request.getAuthKey(), "authKey");
        byte[] encryptedAccountKey = Requests.wrappedKey(request.getEncryptedAccountKey(), "encryptedAccountKey");
        limiter.acquire(AuthLimits.RECOVERY_CLIENT, client);
        limiter.acquire(AuthLimits.RECOVERY_ACCOUNT, email);
        Owner owner = owners.findByEmail(email).orElse(null);
        if (!hasher.matches(recoveryAuthKey, owner == null ? null : owner.recoveryAuthKeyHash())) {
            throw ApiException.unauthenticated();
        }
        limiter.refund(AuthLimits.RECOVERY_CLIENT, client);
        limiter.refund(AuthLimits.RECOVERY_ACCOUNT, email);
        String authKeyHash = hasher.hash(authKey);
        transaction.executeWithoutResult(status -> {
            owners.lockAuthKeyHash(owner.id());
            owners.changePassword(owner.id(), kdf, authKeyHash, encryptedAccountKey);
            sessions.deleteAllOf(owner.id());
        });
    }

    // The same failure limit as login, per owner: a stolen session cannot guess the master password faster.
    /** For other modules, such as the cancellation of an activation: the same check and limits as here. */
    @Override
    public void check(UUID ownerId, byte[] authKey) {
        checkCurrentKey(ownerId, authKey);
    }

    private Owner checkCurrentKey(UUID ownerId, byte[] typedKey) {
        byte[] key = Requests.key(typedKey, "authKey");
        String limitKey = ownerId.toString();
        limiter.acquire(AuthLimits.LOGIN_ACCOUNT, limitKey);
        Owner owner = owners.findById(ownerId).orElseThrow(ApiException::unauthenticated);
        if (!hasher.matches(key, owner.authKeyHash())) {
            throw ApiException.unauthenticated();
        }
        limiter.refund(AuthLimits.LOGIN_ACCOUNT, limitKey);
        return owner;
    }
}
