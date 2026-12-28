package kz.dlp.capsules;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.dlp.shared.error.ApiException;
import org.springframework.stereotype.Component;

/** What other modules may ask about an owner's capsules: the readiness of each for the activation. */
@Component
public class CapsuleCatalog {

    /** One capsule: its committed key version (0 before the first commit) and whether its shares are ready. */
    public record Status(UUID id, int keyVersion, boolean uploadPending, boolean sharesReady, List<UUID> recipientIds) {
    }

    /** A committed capsule as the activation releases it. */
    public record Committed(UUID id, UUID ownerId, int keyVersion, byte[] encryptedTitle, int releaseDelayDays,
            List<UUID> recipientIds) {
    }

    /** The committed content of a capsule, for its recipients after the release. */
    public record Content(int keyVersion, int size, InputStream content) {
    }

    private final Capsules capsules;
    private final CapsuleRepository repository;
    private final FileStorage contents;

    CapsuleCatalog(Capsules capsules, CapsuleRepository repository, FileStorage contents) {
        this.capsules = capsules;
        this.repository = repository;
        this.contents = contents;
    }

    /** The owner's capsules with content and shares of a version (key version 1 or more). */
    public List<Committed> committedOf(UUID ownerId) {
        return capsules.list(ownerId).stream().filter(view -> view.capsule().keyVersion() > 0)
                .map(view -> committed(ownerId, view.capsule())).toList();
    }

    /** One capsule by ID, whoever owns it; the caller checks that the recipient may see it. */
    public Optional<Committed> byId(UUID capsuleId) {
        return repository.findById(capsuleId).filter(row -> row.capsule().keyVersion() > 0)
                .map(row -> committed(row.ownerId(), row.capsule()));
    }

    public Content content(UUID capsuleId) {
        FileStorage.ContentRow row = contents.findCommitted(capsuleId).orElseThrow(ApiException::notFound);
        return new Content(row.keyVersion(), row.sizeBytes(), contents.open(row.id(), row.sizeBytes()));
    }

    private static Committed committed(UUID ownerId, CapsuleRepository.CapsuleRow capsule) {
        return new Committed(capsule.id(), ownerId, capsule.keyVersion(), capsule.encryptedTitle(),
                capsule.releaseDelayDays(), capsule.recipientIds());
    }

    public List<Status> statuses(UUID ownerId) {
        return capsules.list(ownerId).stream()
                .map(view -> new Status(view.capsule().id(), view.capsule().keyVersion(),
                        view.capsule().uploadPending(), view.sharesReady(), view.capsule().recipientIds()))
                .toList();
    }
}
