package kz.dlp.telegram;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.dlp.contract.api.MiniAppApi;
import kz.dlp.contract.model.Confirmation;
import kz.dlp.contract.model.ConfirmationTask;
import kz.dlp.contract.model.InvalidShares;
import kz.dlp.contract.model.InvalidSharesResult;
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
import kz.dlp.activation.ActivationEngine;
import kz.dlp.activation.Confirmations;
import kz.dlp.activation.Release;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.contract.model.ConfirmationTaskBlockedRecipientsInner;
import kz.dlp.contract.model.ConfirmationTaskCapsulesInner;
import kz.dlp.contract.model.ConfirmationTaskCapsulesInnerRecipientsInner;
import kz.dlp.trust.Invitations;
import kz.dlp.trust.PersonKeys;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Mini App operations of the contract: invitations (DIP-41), the person's key and roles (DIP-42), confirmations
 * and the recipients' capsules (DIP-43).
 */
@RestController
class MiniAppController implements MiniAppApi {

    private final Invitations invitations;
    private final PersonKeys keys;
    private final Confirmations confirmations;
    private final ActivationEngine engine;
    private final Release release;
    private final kz.dlp.activation.InvalidShares invalidShares;

    MiniAppController(Invitations invitations, PersonKeys keys, Confirmations confirmations,
            ActivationEngine engine, Release release, kz.dlp.activation.InvalidShares invalidShares) {
        this.invitations = invitations;
        this.keys = keys;
        this.confirmations = confirmations;
        this.engine = engine;
        this.release = release;
        this.invalidShares = invalidShares;
    }

    @Override
    public ResponseEntity<MiniMe> miniGetMe() {
        long user = CurrentTelegramUser.get().getPrincipal();
        MiniMe me = miniMe(invitations.profile(user));
        Map<UUID, String> statuses = release.roleStatuses(user);
        me.getRoles().forEach(role -> role.setStatus(
                MiniMeRolesInner.StatusEnum.fromValue(statuses.getOrDefault(role.getOwnerId(), "ACCEPTED"))));
        return ResponseEntity.ok(me);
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
        CapsuleCatalog.Content content = release.content(CurrentTelegramUser.get().getPrincipal(), capsuleId);
        // Exactly InputStreamResource, as for the owner: Spring streams it with the length from the header.
        return ResponseEntity.ok().header("X-DL-Key-Version", Integer.toString(content.keyVersion()))
                .contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(content.size())
                .body(new InputStreamResource(content.content()));
    }

    @Override
    public ResponseEntity<RecipientCapsuleKeys> miniGetCapsuleKeys(UUID capsuleId) {
        Release.Keys keys = release.keys(CurrentTelegramUser.get().getPrincipal(), capsuleId);
        return ResponseEntity.ok(new RecipientCapsuleKeys(keys.id(), keys.keyVersion(), keys.encryptedTitle(),
                new ArrayList<>(keys.sealedShares())));
    }

    @Override
    public ResponseEntity<ConfirmationTask> miniGetConfirmationTask(UUID ownerId) {
        Confirmations.Task task = confirmations.task(ownerId, CurrentTelegramUser.get().getPrincipal());
        ConfirmationTask json = new ConfirmationTask(task.ownerId(), task.activationId(), task.trustedPersonId(),
                new ArrayList<>(task.capsules().stream().map(capsule -> new ConfirmationTaskCapsulesInner(
                        capsule.capsuleId(), capsule.keyVersion(), capsule.sealedShare(),
                        new ArrayList<>(capsule.recipients().stream()
                                .map(recipient -> new ConfirmationTaskCapsulesInnerRecipientsInner(
                                        recipient.recipientId(), recipient.publicKey()))
                                .toList())))
                        .toList()),
                new ArrayList<>(task.blocked().stream()
                        .map(blocked -> new ConfirmationTaskBlockedRecipientsInner(blocked.capsuleId(),
                                blocked.recipientId()))
                        .toList()));
        if (task.afterRelease()) {
            json.setAfterRelease(true);
        }
        return ResponseEntity.ok(json);
    }

    @Override
    public ResponseEntity<KeyCheckChallenge> miniGetKeyCheckChallenge() {
        PersonKeys.Challenge challenge = keys.challenge(CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.ok(new KeyCheckChallenge(challenge.value(),
                OffsetDateTime.ofInstant(challenge.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<List<RecipientCapsule>> miniListCapsules() {
        return ResponseEntity.ok(release.recipientCapsules(CurrentTelegramUser.get().getPrincipal()).stream()
                .map(capsule -> {
                    RecipientCapsule json = new RecipientCapsule(capsule.id(), capsule.ownerName(),
                            capsule.available() ? RecipientCapsule.StatusEnum.AVAILABLE
                                    : RecipientCapsule.StatusEnum.SCHEDULED);
                    json.setEncryptedTitle(capsule.encryptedTitle());
                    json.setAvailableFrom(capsule.availableFrom() == null ? null
                            : OffsetDateTime.ofInstant(capsule.availableFrom(), ZoneOffset.UTC));
                    return json;
                }).toList());
    }

    @Override
    public ResponseEntity<MiniMe> miniReplaceKey(PublicKeyRequest publicKeyRequest) {
        return ResponseEntity.ok(miniMe(keys.replace(CurrentTelegramUser.get().getPrincipal(),
                publicKeyRequest.getPublicKey())));
    }

    @Override
    public ResponseEntity<InvalidSharesResult> miniReportInvalidShares(UUID capsuleId, InvalidShares body) {
        return ResponseEntity.ok(new InvalidSharesResult(InvalidSharesResult.OutcomeEnum.fromValue(
                invalidShares.report(CurrentTelegramUser.get().getPrincipal(), capsuleId, body.getSealedShares())
                        .name())));
    }

    @Override
    public ResponseEntity<Void> miniReportEvent(UUID ownerId) {
        engine.report(ownerId, CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> miniReportKeyLost() {
        keys.reportLost(CurrentTelegramUser.get().getPrincipal());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> miniSubmitConfirmation(UUID ownerId, Confirmation confirmation) {
        confirmations.submit(ownerId, CurrentTelegramUser.get().getPrincipal(),
                confirmation.getActivationId().toString(), confirmation.getIssuedAt(),
                confirmation.getItems().stream().map(item -> new Confirmations.Item(item.getCapsuleId(),
                        item.getKeyVersion(), item.getRecipientId(), item.getSealedShare())).toList(),
                confirmation.getSignature());
        return ResponseEntity.accepted().build();
    }

    @Override
    public ResponseEntity<Void> miniSubmitKeyCheck(KeyCheckResponse keyCheckResponse) {
        keys.check(CurrentTelegramUser.get().getPrincipal(), keyCheckResponse.getChallenge(),
                keyCheckResponse.getSignature());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> miniWithdrawConfirmation(UUID ownerId, UUID activationId) {
        confirmations.withdraw(ownerId, CurrentTelegramUser.get().getPrincipal(), activationId);
        return ResponseEntity.noContent().build();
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

}
