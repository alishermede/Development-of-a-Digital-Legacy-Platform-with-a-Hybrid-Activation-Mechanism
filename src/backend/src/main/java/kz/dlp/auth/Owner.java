package kz.dlp.auth;

import java.util.UUID;
import kz.dlp.contract.model.OwnerSession;
import org.jspecify.annotations.Nullable;

/** A row of {@code owner}: a confirmed account (V1). */
record Owner(UUID id, String email, Kdf kdf, String authKeyHash, String recoveryAuthKeyHash, byte[] publicKey,
        byte[] encryptedAccountKey, byte[] encryptedAccountKeyByRecoveryKey, byte[] encryptedPrivateKey,
        String language, @Nullable String timeZone, @Nullable String name) {

    /** What login and {@code GET /auth/session} return; TOTP is not available yet. */
    OwnerSession toSession() {
        OwnerSession session = new OwnerSession(id, email, kdf.toContract(), publicKey, encryptedAccountKey,
                encryptedPrivateKey, OwnerSession.LanguageEnum.fromValue(language), false);
        session.setName(name);
        return session;
    }
}
