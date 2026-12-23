package kz.dlp.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import kz.dlp.activation.OwnerChannels;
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
    private final OwnerChannels channels;
    private final HttpServletRequest request;

    AuthController(Registrations registrations, Logins logins, Credentials credentials, OwnerNames names,
            OwnerChannels channels, HttpServletRequest request) {
        this.registrations = registrations;
        this.logins = logins;
        this.credentials = credentials;
        this.names = names;
        this.channels = channels;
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
                .body(session(login.owner()));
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
        return ResponseEntity.ok(session(logins.current(CurrentOwner.id())));
    }

    @Override
    public ResponseEntity<Void> changePassword(PasswordChange passwordChange) {
        String csrf = credentials.changePassword(CurrentOwner.id(), sessionHash(), passwordChange);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, SessionCookies.csrf(csrf)).build();
    }

    @Override
    public ResponseEntity<OwnerSession> updateAccount(AccountUpdate accountUpdate) {
        return ResponseEntity.ok(session(names.rename(CurrentOwner.id(), accountUpdate.getName())));
    }

    @Override
    public ResponseEntity<OwnerTelegramLink> createOwnerTelegramLink() {
        OwnerChannels.TelegramLink link = channels.createTelegramLink(CurrentOwner.id());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new OwnerTelegramLink(link.botLink(), OffsetDateTime.ofInstant(link.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<Void> deleteOwnerTelegramLink() {
        channels.unlinkTelegram(CurrentOwner.id());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<PhoneCodeSent> setOwnerPhone(PhoneRequest phoneRequest) {
        OwnerChannels.CodeSent sent = channels.requestPhoneCode(CurrentOwner.id(), phoneRequest.getPhone());
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new PhoneCodeSent(sent.smsSent(), OffsetDateTime.ofInstant(sent.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<Void> deleteOwnerPhone() {
        channels.removePhone(CurrentOwner.id());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<OwnerSession> verifyOwnerPhone(PhoneCode phoneCode) {
        channels.verifyPhone(CurrentOwner.id(), phoneCode.getCode());
        return ResponseEntity.ok(session(logins.current(CurrentOwner.id())));
    }

    // The session with the owner's channels (contract v0.8.0).
    private OwnerSession session(Owner owner) {
        OwnerSession session = owner.toSession();
        OwnerChannels.View view = channels.view(owner.id());
        session.setTelegramLinked(view.telegramLinked());
        session.setPhoneMasked(view.phoneMasked());
        return session;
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
