package kz.dlp.capsules;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What other modules may ask about an owner's capsules: the readiness of each for the activation. */
@Component
public class CapsuleCatalog {

    /** One capsule: its committed key version (0 before the first commit) and whether its shares are ready. */
    public record Status(UUID id, int keyVersion, boolean uploadPending, boolean sharesReady, List<UUID> recipientIds) {
    }

    private final Capsules capsules;

    CapsuleCatalog(Capsules capsules) {
        this.capsules = capsules;
    }

    public List<Status> statuses(UUID ownerId) {
        return capsules.list(ownerId).stream()
                .map(view -> new Status(view.capsule().id(), view.capsule().keyVersion(),
                        view.capsule().uploadPending(), view.sharesReady(), view.capsule().recipientIds()))
                .toList();
    }
}
