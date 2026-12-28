package kz.dlp.capsules;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import kz.dlp.contract.api.CapsulesApi;
import kz.dlp.contract.model.Capsule;
import kz.dlp.contract.model.CapsuleCreate;
import kz.dlp.contract.model.CapsuleUpdate;
import kz.dlp.contract.model.PendingUpload;
import kz.dlp.contract.model.ShareSet;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import kz.dlp.shared.security.CurrentOwner;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** The capsule operations of the contract. */
@RestController
class CapsulesController implements CapsulesApi {

    static final String KEY_VERSION = "X-DL-Key-Version";

    private final Capsules capsules;
    private final HttpServletRequest request;

    CapsulesController(Capsules capsules, HttpServletRequest request) {
        this.capsules = capsules;
        this.request = request;
    }

    @Override
    public ResponseEntity<List<Capsule>> listCapsules() {
        return ResponseEntity.ok(capsules.list(CurrentOwner.id()).stream().map(CapsulesController::capsule).toList());
    }

    @Override
    public ResponseEntity<Capsule> createCapsule(CapsuleCreate body) {
        Integer delay = body.getReleaseDelayDays();
        Capsules.CapsuleView created = capsules.create(CurrentOwner.id(), body.getId(), body.getEncryptedTitle(),
                body.getOwnerWrappedKey(), delay == null ? 0 : delay, body.getRecipientIds());
        return ResponseEntity.status(HttpStatus.CREATED).body(capsule(created));
    }

    @Override
    public ResponseEntity<Capsule> getCapsule(UUID capsuleId) {
        return ResponseEntity.ok(capsule(capsules.get(CurrentOwner.id(), capsuleId)));
    }

    @Override
    public ResponseEntity<Capsule> updateCapsule(UUID capsuleId, CapsuleUpdate body) {
        return ResponseEntity.ok(capsule(capsules.update(CurrentOwner.id(), capsuleId, body.getEncryptedTitle(),
                body.getKeyVersion(), body.getReleaseDelayDays(), body.getRecipientIds())));
    }

    @Override
    public ResponseEntity<Void> deleteCapsule(UUID capsuleId) {
        capsules.delete(CurrentOwner.id(), capsuleId);
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<PendingUpload> uploadCapsuleContent(UUID capsuleId, Integer keyVersion, Resource body) {
        if (request.getContentType() == null) {
            // Spring takes a body without a type for application/octet-stream; the contract asks for the type.
            ApiException unsupported = new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    ProblemCodes.UNSUPPORTED_MEDIA_TYPE, null);
            unsupported.getHeaders().setAccept(List.of(MediaType.APPLICATION_OCTET_STREAM));
            throw unsupported;
        }
        FileStorage.ContentRow upload;
        try {
            upload = capsules.upload(CurrentOwner.id(), capsuleId, keyVersion, request.getContentLengthLong(),
                    body.getInputStream());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(new PendingUpload(upload.id(), upload.keyVersion(),
                upload.sizeBytes(), OffsetDateTime.ofInstant(upload.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<Resource> downloadCapsuleContent(UUID capsuleId) {
        Capsules.Download download = capsules.download(CurrentOwner.id(), capsuleId);
        // Exactly InputStreamResource: Spring then streams it and takes the length from the header, not the stream.
        return ResponseEntity.ok()
                .header(KEY_VERSION, Integer.toString(download.keyVersion()))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(download.size())
                .body(new InputStreamResource(download.content()));
    }

    @Override
    public ResponseEntity<Void> commitCapsuleShares(UUID capsuleId, ShareSet body) {
        capsules.commit(CurrentOwner.id(), capsuleId, body.getKeyVersion(), body.getUploadId(), body.getK(),
                body.getN(), body.getScheme().getValue(), body.getEncryptedTitle(), body.getOwnerWrappedKey(),
                body.getRecipients().stream().map(recipient -> new Capsules.NamedRecipient(recipient.getRecipientId(),
                        recipient.getPublicKey())).toList(),
                body.getShares().stream()
                        .map(share -> new Capsules.Share(share.getTrustedPersonId(), share.getSealedShare()))
                        .toList());
        return ResponseEntity.noContent().build();
    }

    private static Capsule capsule(Capsules.CapsuleView view) {
        CapsuleRepository.CapsuleRow row = view.capsule();
        Capsule capsule = new Capsule(row.id(), row.encryptedTitle(), row.keyVersion(), row.releaseDelayDays(),
                row.recipientIds(), view.sharesReady(), row.uploadPending());
        capsule.setOwnerWrappedKey(row.ownerWrappedKey());
        capsule.setSizeBytes(row.sizeBytes());
        capsule.setUpdatedAt(OffsetDateTime.ofInstant(row.updatedAt(), ZoneOffset.UTC));
        return capsule;
    }
}
