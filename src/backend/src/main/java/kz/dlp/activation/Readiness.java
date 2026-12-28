package kz.dlp.activation;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Whether an owner's configuration is ready for the activation (contract, {@code arm}; FR-INV-07): the list of
 * readiness issues, empty when it is ready. In ACTIVE the process needs only enough trusted persons who can confirm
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
    private final ShareVault shares;
    private final TrustNetwork trust;
    private final ActivationSettingsService settings;
    private final OwnerChannels channels;

    Readiness(CapsuleCatalog capsules, ShareVault shares, TrustNetwork trust, ActivationSettingsService settings,
            OwnerChannels channels) {
        this.capsules = capsules;
        this.shares = shares;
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

    /**
     * How many confirmations start the waiting period: the owner's k, or more while a capsule still has shares made
     * with a larger k. A new k reaches a capsule only with its next commit of shares, and fewer confirmations than
     * the k of its shares could never open it.
     */
    int confirmationsNeeded(UUID ownerId) {
        return needed(ownerId, committedShares(ownerId));
    }

    /**
     * What ACTIVE needs (section 7.5): as many trusted persons who can really confirm as confirmations are needed.
     * Such a person has a VERIFIED key and, for every capsule with shares, a share sealed to exactly this key.
     *
     * <p>Only a larger k, a removed role or person and a lost key can end this, and each of them publishes
     * {@code TrustChanged}. A commit of shares, a deleted capsule and a newly verified key never lower the number of
     * such persons nor raise the number needed.
     */
    boolean enoughTrustedPersons(UUID ownerId) {
        Collection<ShareVault.ShareSetState> sets = committedShares(ownerId);
        return able(ownerId, sets).size() >= needed(ownerId, sets);
    }

    /**
     * Whether this person can confirm every capsule now, in the sense of {@link #enoughTrustedPersons}. Only such
     * confirmations count: when as many as needed did, every capsule has at least the k shares of its own for each
     * recipient whose key stayed VERIFIED meanwhile.
     */
    boolean canConfirm(UUID ownerId, UUID personId) {
        return able(ownerId, committedShares(ownerId)).contains(personId);
    }

    private Set<UUID> able(UUID ownerId, Collection<ShareVault.ShareSetState> sets) {
        return trust.verifiedTrustedPersons(ownerId).entrySet().stream()
                .filter(person -> sets.stream().allMatch(set -> MessageDigest.isEqual(person.getValue(),
                        set.sealedTo().get(person.getKey()))))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    private int needed(UUID ownerId, Collection<ShareVault.ShareSetState> sets) {
        int k = settings.settings(ownerId).k();
        for (ShareVault.ShareSetState set : sets) {
            k = Math.max(k, set.k());
        }
        return k;
    }

    private Collection<ShareVault.ShareSetState> committedShares(UUID ownerId) {
        return shares.find(capsules.statuses(ownerId).stream().map(CapsuleCatalog.Status::id).toList()).values();
    }
}
