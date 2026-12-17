package kz.dlp.activation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Whether an owner's configuration is ready for the activation (contract, {@code arm}; FR-INV-07): the list of
 * readiness issues, empty when it is ready. In ACTIVE the process needs only k trusted persons with VERIFIED keys
 * ({@link #enoughTrustedPersons}); the other issues are warnings there.
 */
@Component
class Readiness {

    /** {@code ReadinessIssue}. */
    record Issue(String code, @Nullable UUID capsuleId, @Nullable UUID personId, @Nullable String channel) {

        static Issue of(String code) {
            return new Issue(code, null, null, null);
        }
    }

    private final CapsuleCatalog capsules;
    private final TrustNetwork trust;
    private final ActivationSettingsService settings;
    private final OwnerChannels channels;

    Readiness(CapsuleCatalog capsules, TrustNetwork trust, ActivationSettingsService settings,
            OwnerChannels channels) {
        this.capsules = capsules;
        this.trust = trust;
        this.settings = settings;
        this.channels = channels;
    }

    List<Issue> issues(UUID ownerId, boolean rekeyRequired) {
        List<Issue> issues = new ArrayList<>();
        if (rekeyRequired) {
            issues.add(Issue.of("REKEY_REQUIRED"));
        }
        List<CapsuleCatalog.Status> owned = capsules.statuses(ownerId);
        if (owned.isEmpty()) {
            issues.add(Issue.of("NO_CAPSULES"));
        }
        Set<UUID> recipients = new HashSet<>();
        for (CapsuleCatalog.Status capsule : owned) {
            if (capsule.uploadPending()) {
                issues.add(new Issue("UPLOAD_PENDING", capsule.id(), null, null));
            }
            if (capsule.keyVersion() == 0) {
                issues.add(new Issue("SHARES_MISSING", capsule.id(), null, null));
            } else if (!capsule.sharesReady()) {
                issues.add(new Issue("SHARES_OUTDATED", capsule.id(), null, null));
            }
            recipients.addAll(capsule.recipientIds());
        }
        if (!enoughTrustedPersons(ownerId)) {
            issues.add(Issue.of("NOT_ENOUGH_TRUSTED_PERSONS"));
        }
        Map<UUID, TrustNetwork.PersonStatus> persons = trust.persons(ownerId).stream()
                .collect(Collectors.toMap(TrustNetwork.PersonStatus::id, Function.identity()));
        for (UUID recipientId : recipients.stream().sorted().toList()) {
            TrustNetwork.PersonStatus person = persons.get(recipientId);
            if (person == null || !person.accepted()) {
                issues.add(new Issue("INVITATION_NOT_ACCEPTED", null, recipientId, null));
            } else if ("LOST".equals(person.keyStatus())) {
                issues.add(new Issue("KEY_LOST", null, recipientId, null));
            } else if (!"VERIFIED".equals(person.keyStatus())) {
                issues.add(new Issue("KEY_NOT_VERIFIED", null, recipientId, null));
            }
        }
        ActivationSettingsStore.Settings saved = settings.settings(ownerId);
        if (saved.telegram() && channels.telegramUser(ownerId) == null) {
            issues.add(new Issue("CHANNEL_NOT_LINKED", null, null, "TELEGRAM"));
        }
        if (saved.sms() && channels.phone(ownerId) == null) {
            issues.add(new Issue("CHANNEL_NOT_LINKED", null, null, "SMS"));
        }
        return issues;
    }

    /** At least k trusted persons with VERIFIED keys: what ACTIVE needs (section 7.5). */
    boolean enoughTrustedPersons(UUID ownerId) {
        return trust.verifiedTrustedPersons(ownerId).size() >= settings.settings(ownerId).k();
    }
}
