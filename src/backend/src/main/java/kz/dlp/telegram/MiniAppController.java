package kz.dlp.telegram;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import kz.dlp.contract.api.MiniAppApi;
import kz.dlp.contract.model.Confirmation;
import kz.dlp.contract.model.ConfirmationTask;
import kz.dlp.contract.model.InvitationAccept;
import kz.dlp.contract.model.InvitationDetails;
import kz.dlp.contract.model.KeyCheckChallenge;
import kz.dlp.contract.model.KeyCheckResponse;
import kz.dlp.contract.model.KeyStatus;
import kz.dlp.contract.model.MiniMe;
import kz.dlp.contract.model.MiniMeRolesInner;
import kz.dlp.contract.model.PublicKeyRequest;
import kz.dlp.contract.model.RecipientCapsule;
import kz.dlp.contract.model.RecipientCapsuleKeys;
import kz.dlp.contract.model.Role;
import kz.dlp.shared.security.CurrentTelegramUser;
import kz.dlp.shared.security.TelegramAuthentication;
import kz.dlp.trust.Invitations;
import kz.dlp.trust.PersonKeys;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Mini App operations of the contract: invitations (DIP-41), the person's key and roles (DIP-42). Confirmations
 * and capsules for recipients come with the activation (DIP-43); until then the security configuration denies their
 * paths, so those methods are never called. The list of a recipient's capsules is already open and empty, because no
 * capsule is released before the activation exists.
 */
@RestController
class MiniAppController implements MiniAppApi {

    private final Invitations invitations;
    private final PersonKeys keys;

    MiniAppController(Invitations invitations, PersonKeys keys) {
        this.invitations = invitations;
        this.keys = keys;
    }

    @Override
    public ResponseEntity<MiniMe> miniGetMe() {
        return ResponseEntity.ok(miniMe(invitations.profile(CurrentTelegramUser.get().getPrincipal())));
    }

    @Override
    public ResponseEntity<InvitationDetails> miniGetInvitation(String token) {
        Invitations.Details details = invitations.details(token, CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.ok(new InvitationDetails(details.ownerName(),
                roles(details.trustedPerson(), details.recipient()), details.phoneVerified(),
                OffsetDateTime.ofInstant(details.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<MiniMe> miniAcceptInvitation(String token, InvitationAccept body) {
        TelegramAuthentication user = CurrentTelegramUser.get();
        String language = body.getLanguage() != null ? body.getLanguage().getValue() : language(user.languageCode());
        return ResponseEntity.ok(miniMe(invitations.accept(token, user.getPrincipal(),
                Boolean.TRUE.equals(body.getConsent()), body.getPublicKey(), language)));
    }

    @Override
    public ResponseEntity<Void> miniDeclineInvitation(String token) {
        invitations.decline(token, CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> miniDeclineRole(UUID ownerId) {
        keys.declineRole(CurrentTelegramUser.get().getPrincipal(), ownerId);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Resource> miniDownloadCapsuleContent(UUID capsuleId) {
        throw notYet();
    }

    @Override
    public ResponseEntity<RecipientCapsuleKeys> miniGetCapsuleKeys(UUID capsuleId) {
        throw notYet();
    }

    @Override
    public ResponseEntity<ConfirmationTask> miniGetConfirmationTask(UUID ownerId) {
        throw notYet();
    }

    @Override
    public ResponseEntity<KeyCheckChallenge> miniGetKeyCheckChallenge() {
        PersonKeys.Challenge challenge = keys.challenge(CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.ok(new KeyCheckChallenge(challenge.value(),
                OffsetDateTime.ofInstant(challenge.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<List<RecipientCapsule>> miniListCapsules() {
        // No capsule is released before the activation exists (DIP-43); the Mini App loads this list for every
        // recipient, so it answers instead of 403.
        return ResponseEntity.ok(List.of());
    }

    @Override
    public ResponseEntity<MiniMe> miniReplaceKey(PublicKeyRequest publicKeyRequest) {
        return ResponseEntity.ok(miniMe(keys.replace(CurrentTelegramUser.get().getPrincipal(),
                publicKeyRequest.getPublicKey())));
    }

    @Override
    public ResponseEntity<Void> miniReportKeyLost() {
        keys.reportLost(CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> miniSubmitConfirmation(UUID ownerId, Confirmation confirmation) {
        throw notYet();
    }

    @Override
    public ResponseEntity<Void> miniSubmitKeyCheck(KeyCheckResponse keyCheckResponse) {
        keys.check(CurrentTelegramUser.get().getPrincipal(), keyCheckResponse.getChallenge(),
                keyCheckResponse.getSignature());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> miniWithdrawConfirmation(UUID ownerId, UUID activationId) {
        throw notYet();
    }

    private static MiniMe miniMe(Invitations.Profile profile) {
        List<MiniMeRolesInner> roles = profile.roles().stream()
                .map(role -> new MiniMeRolesInner(role.ownerId(), role.ownerName(),
                        roles(role.trustedPerson(), role.recipient()), MiniMeRolesInner.StatusEnum.ACCEPTED))
                .toList();
        MiniMe me = new MiniMe(KeyStatus.fromValue(profile.keyStatus()), new ArrayList<>(roles));
        if (profile.language() != null) {
            me.setLanguage(MiniMe.LanguageEnum.fromValue(profile.language()));
        }
        me.setPublicKey(profile.publicKey());
        return me;
    }

    private static List<Role> roles(boolean trustedPerson, boolean recipient) {
        List<Role> roles = new ArrayList<>();
        if (trustedPerson) {
            roles.add(Role.TRUSTED_PERSON);
        }
        if (recipient) {
            roles.add(Role.RECIPIENT);
        }
        return roles;
    }

    /** The Telegram app's language when the Mini App sent none: Kazakh for kk, otherwise Russian. */
    static @Nullable String language(@Nullable String telegramLanguage) {
        if (telegramLanguage == null) {
            return null;
        }
        return telegramLanguage.startsWith("kk") ? "kk" : "ru";
    }

    private static UnsupportedOperationException notYet() {
        return new UnsupportedOperationException("Comes with DIP-43");
    }
}
