package kz.dlp.auth;

import jakarta.servlet.http.HttpServletRequest;
import kz.dlp.contract.api.AuthApi;
import kz.dlp.contract.model.EmailRequest;
import kz.dlp.contract.model.KdfParams;
import kz.dlp.contract.model.LoginRequest;
import kz.dlp.contract.model.AccountUpdate;
import kz.dlp.contract.model.OwnerSession;
import kz.dlp.contract.model.OwnerTelegramLink;
import kz.dlp.contract.model.PhoneCode;
import kz.dlp.contract.model.PhoneCodeSent;
import kz.dlp.contract.model.PhoneRequest;
import kz.dlp.contract.model.PasswordChange;
import kz.dlp.contract.model.ReauthRequest;
import kz.dlp.contract.model.RecoveryComplete;
import kz.dlp.contract.model.RecoveryStartResponse;
import kz.dlp.contract.model.RegisterRequest;
import kz.dlp.contract.model.TokenRequest;
import kz.dlp.shared.security.CurrentOwner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The auth operations of the contract. Rate limits count per client address, which is the peer address or, behind
 * the web server, the address it forwards ({@code server.forward-headers-strategy}).
 */
@RestController
class AuthController implements AuthApi {

    private final Registrations registrations;
    private final Logins logins;
    private final Credentials credentials;
    private final OwnerNames names;
    private final HttpServletRequest request;

    AuthController(Registrations registrations, Logins logins, Credentials credentials, OwnerNames names,
            HttpServletRequest request) {
        this.registrations = registrations;
        this.logins = logins;
        this.credentials = credentials;
        this.names = names;
        this.request = request;
    }

    @Override
    public ResponseEntity<KdfParams> prelogin(EmailRequest emailRequest) {
        return ResponseEntity.ok(logins.prelogin(emailRequest.getEmail(), client()));
    }

    @Override
    public ResponseEntity<Void> register(RegisterRequest registerRequest) {
        registrations.register(registerRequest, client());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @Override
    public ResponseEntity<Void> confirmEmail(TokenRequest tokenRequest) {
        registrations.confirm(tokenRequest.getToken(), client());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> resendConfirmationEmail(EmailRequest emailRequest) {
        registrations.resend(emailRequest.getEmail(), client());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<OwnerSession> login(LoginRequest loginRequest) {
        Logins.Login login = logins.login(loginRequest, client());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.session(login.sessionToken()),
                        SessionCookies.csrf(login.csrfToken()))
                .body(login.owner().toSession());
    }

    @Override
    public ResponseEntity<Void> logout() {
        logins.logout((byte[]) request.getAttribute(OwnerSessionAuthenticator.TOKEN_HASH));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.clearSession(), SessionCookies.clearCsrf())
                .build();
    }

    @Override
    public ResponseEntity<OwnerSession> getSession() {
        return ResponseEntity.ok(logins.current(CurrentOwner.id()).toSession());
    }

    @Override
    public ResponseEntity<Void> changePassword(PasswordChange passwordChange) {
        String csrf = credentials.changePassword(CurrentOwner.id(), sessionHash(), passwordChange);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, SessionCookies.csrf(csrf)).build();
    }

    @Override
    public ResponseEntity<OwnerSession> updateAccount(AccountUpdate accountUpdate) {
        return ResponseEntity.ok(names.rename(CurrentOwner.id(), accountUpdate.getName()).toSession());
    }

    @Override
    public ResponseEntity<Void> deleteAccount(ReauthRequest reauthRequest) {
        credentials.deleteAccount(CurrentOwner.id(), reauthRequest.getAuthKey());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, SessionCookies.clearSession(), SessionCookies.clearCsrf())
                .build();
    }

    @Override
    public ResponseEntity<RecoveryStartResponse> startRecovery(EmailRequest emailRequest) {
        return ResponseEntity.ok(credentials.startRecovery(emailRequest.getEmail(), client()));
    }

    @Override
    public ResponseEntity<Void> completeRecovery(RecoveryComplete recoveryComplete) {
        credentials.completeRecovery(recoveryComplete, client());
        return ResponseEntity.noContent().build();
    }

    // Operations of a later contract version: the owner's channels come with DIP-43.
    // The security configuration denies their paths until then, so these methods are never called.

    @Override
    public ResponseEntity<OwnerTelegramLink> createOwnerTelegramLink() {
        throw notYet();
    }

    @Override
    public ResponseEntity<Void> deleteOwnerTelegramLink() {
        throw notYet();
    }

    @Override
    public ResponseEntity<PhoneCodeSent> setOwnerPhone(PhoneRequest phoneRequest) {
        throw notYet();
    }

    @Override
    public ResponseEntity<Void> deleteOwnerPhone() {
        throw notYet();
    }

    @Override
    public ResponseEntity<OwnerSession> verifyOwnerPhone(PhoneCode phoneCode) {
        throw notYet();
    }

    private static UnsupportedOperationException notYet() {
        return new UnsupportedOperationException("Comes with a later task of the contract");
    }

    private String client() {
        return request.getRemoteAddr();
    }

    private byte[] sessionHash() {
        Object hash = request.getAttribute(OwnerSessionAuthenticator.TOKEN_HASH);
        if (hash instanceof byte[] bytes) {
            return bytes;
        }
        throw new IllegalStateException("The request has no owner session");
    }
}
