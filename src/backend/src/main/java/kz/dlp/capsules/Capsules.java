package kz.dlp.capsules;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.ActivationPhase;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Capsules of an owner (FR-OWN-02…05): metadata, encrypted content and the commit that switches content, title,
 * wrapped key and shares to a new key version in one transaction (FR-CRY-08). Content and shares are opaque to the
 * server. Times here use the real clock.
 *
 * <p>Changes are refused while the activation process asks and after the release ({@link ActivationPhase}).
 */
@Service
class Capsules {

    static final int MAX_CAPSULES = 20;
    /** 50,000,000 bytes of plaintext + version, nonce and tag (contract, uploadCapsuleContent). */
    static final int MAX_CIPHERTEXT_BYTES = 50_000_029;
    /** The smallest ciphertext of the crypto core: version, nonce and tag of an empty plaintext. */
    static final int MIN_CIPHERTEXT_BYTES = 29;
    static final int MAX_TITLE_BYTES = 4096;
    static final int MAX_WRAPPED_KEY_BYTES = 1024;
    static final int MAX_SEALED_SHARE_BYTES = 1024;
    static final Duration PENDING_LIFETIME = Duration.ofHours(24);

    /** A capsule with the readiness of its shares. */
    record CapsuleView(CapsuleRepository.CapsuleRow capsule, boolean sharesReady) {
    }

    /** A share of a commit: the trusted person and the sealed bytes. */
    record Share(UUID personId, byte[] sealedShare) {
    }

    /** A recipient whom the shares of a commit name, with the key inside the shares. */
    record NamedRecipient(UUID personId, byte[] publicKey) {
    }

    /** What a download sends: the key version and a stream of {@code size} bytes. */
    record Download(int keyVersion, int size, InputStream content) {
    }

    private final CapsuleRepository capsules;
    private final FileStorage contents;
    private final ShareVault shares;
    private final TrustNetwork trust;
    private final OwnerLock ownerLock;
    private final ActivationPhase phase;
    private final SecurityClock clock;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;

    Capsules(CapsuleRepository capsules, FileStorage contents, ShareVault shares, TrustNetwork trust,
            OwnerLock ownerLock, ActivationPhase phase, SecurityClock clock, TransactionTemplate transaction,
            ApplicationEventPublisher events) {
        this.phase = phase;
        this.capsules = capsules;
        this.contents = contents;
        this.shares = shares;
        this.trust = trust;
        this.ownerLock = ownerLock;
        this.clock = clock;
        this.transaction = transaction;
        this.events = events;
    }

    @Transactional(readOnly = true)
    List<CapsuleView> list(UUID ownerId) {
        return views(ownerId, capsules.findByOwner(ownerId, clock.now()));
    }

    @Transactional(readOnly = true)
    CapsuleView get(UUID ownerId, UUID capsuleId) {
        return views(ownerId, List.of(find(ownerId, capsuleId))).getFirst();
    }

    @Transactional
    CapsuleView create(UUID ownerId, UUID capsuleId, byte[] encryptedTitle, byte[] ownerWrappedKey,
            int releaseDelayDays, Set<UUID> recipientIds) {
        requireSize("encryptedTitle", encryptedTitle, MIN_CIPHERTEXT_BYTES, MAX_TITLE_BYTES);
        requireSize("ownerWrappedKey", ownerWrappedKey, MIN_CIPHERTEXT_BYTES, MAX_WRAPPED_KEY_BYTES);
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        if (capsules.exists(capsuleId)) {
            throw ApiException.conflict(CapsuleCodes.CAPSULE_EXISTS, null);
        }
        if (capsules.count(ownerId) >= MAX_CAPSULES) {
            throw ApiException.conflict(CapsuleCodes.LIMIT_REACHED, null);
        }
        requireRecipients(ownerId, recipientIds, List.of());
        Instant now = clock.now();
        capsules.insert(capsuleId, ownerId, encryptedTitle, ownerWrappedKey, releaseDelayDays, now);
        capsules.replaceRecipients(capsuleId, recipientIds);
        return get(ownerId, capsuleId);
    }

    /** A new title, release delay or recipients; {@code null} keeps the current value. */
    @Transactional
    CapsuleView update(UUID ownerId, UUID capsuleId, byte @Nullable [] encryptedTitle, @Nullable Integer keyVersion,
            @Nullable Integer releaseDelayDays, @Nullable Set<UUID> recipientIds) {
        if (encryptedTitle != null) {
            if (keyVersion == null) {
                throw ApiException.invalid("Invalid value: keyVersion.");
            }
            requireSize("encryptedTitle", encryptedTitle, MIN_CIPHERTEXT_BYTES, MAX_TITLE_BYTES);
        }
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        CapsuleRepository.CapsuleRow capsule = find(ownerId, capsuleId);
        if (encryptedTitle != null) {
            if (keyVersion != capsule.keyVersion()) {
                throw ApiException.conflict(CapsuleCodes.STALE_VERSION, null);
            }
            if (capsule.uploadPending()) {
                throw ApiException.conflict(CapsuleCodes.UPLOAD_PENDING, null);
            }
        }
        if (recipientIds != null) {
            requireRecipients(ownerId, recipientIds, capsule.recipientIds());
            capsules.replaceRecipients(capsuleId, recipientIds);
        }
        capsules.update(capsuleId, encryptedTitle == null ? capsule.encryptedTitle() : encryptedTitle,
                releaseDelayDays == null ? capsule.releaseDelayDays() : releaseDelayDays, clock.now());
        return get(ownerId, capsuleId);
    }

    @Transactional
    void delete(UUID ownerId, UUID capsuleId) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        if (!capsules.delete(ownerId, capsuleId)) {
            throw ApiException.notFound();
        }
    }

    /**
     * Stores an upload as pending. The capsule and the version are checked before the body is read. The body goes to
     * a temporary file first, so a slow client holds no database connection; the database then reads the file in one
     * short transaction under the owner lock.
     */
    FileStorage.ContentRow upload(UUID ownerId, UUID capsuleId, int keyVersion, long declaredLength,
            InputStream body) {
        CapsuleRepository.CapsuleRow capsule = find(ownerId, capsuleId);
        // Refused before the body is read, so a refused upload keeps no connection and no temporary file busy
        // (review of #54); store() checks again under the owner lock.
        phase.requireChangesAllowed(ownerId);
        if (keyVersion != capsule.keyVersion() + 1) {
            throw ApiException.conflict(CapsuleCodes.STALE_VERSION, null);
        }
        if (declaredLength > MAX_CIPHERTEXT_BYTES) {
            throw tooLarge();
        }
        Path file = null;
        try {
            file = Files.createTempFile("dl-upload-", ".bin");
            int size = copy(body, file);
            if (size < MIN_CIPHERTEXT_BYTES) {
                throw ApiException.invalid("Invalid value: body.");
            }
            Path stored = file;
            return transaction.execute(status -> store(ownerId, capsuleId, keyVersion, stored, size));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // The file is in the temporary directory and holds only ciphertext.
                }
            }
        }
    }

    private FileStorage.ContentRow store(UUID ownerId, UUID capsuleId, int keyVersion, Path file, int size) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        Instant now = clock.now();
        // The version may have moved while the body was arriving.
        if (keyVersion != find(ownerId, capsuleId).keyVersion() + 1) {
            throw ApiException.conflict(CapsuleCodes.STALE_VERSION, null);
        }
        contents.deleteExpired(now);
        contents.deletePending(capsuleId);
        UUID uploadId = UUID.randomUUID();
        Instant expiresAt = now.plus(PENDING_LIFETIME);
        try (InputStream in = Files.newInputStream(file)) {
            contents.insertPending(uploadId, capsuleId, keyVersion, in, size, now, expiresAt);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new FileStorage.ContentRow(uploadId, keyVersion, size, false, expiresAt);
    }

    /** The committed content; 404 while nothing is committed. */
    @Transactional(readOnly = true)
    Download download(UUID ownerId, UUID capsuleId) {
        find(ownerId, capsuleId);
        FileStorage.ContentRow content = contents.findCommitted(capsuleId).orElseThrow(ApiException::notFound);
        return new Download(content.keyVersion(), content.sizeBytes(),
                contents.open(content.id(), content.sizeBytes()));
    }

    /**
     * Commits shares (PUT /capsules/{id}/shares): with {@code uploadId} a new key version with its content, title and
     * wrapped key; without it a re-split of the current key. The shares go exactly to the trusted persons whose keys
     * are VERIFIED, with the owner's k (contract v0.5.0), and name exactly the recipients of the capsule whose keys
     * are VERIFIED (contract v0.13.0).
     */
    @Transactional
    void commit(UUID ownerId, UUID capsuleId, int keyVersion, @Nullable UUID uploadId, int k, int n, String scheme,
            byte[] encryptedTitle, byte[] ownerWrappedKey, List<NamedRecipient> named, List<Share> shareList) {
        requireSize("encryptedTitle", encryptedTitle, MIN_CIPHERTEXT_BYTES, MAX_TITLE_BYTES);
        requireSize("ownerWrappedKey", ownerWrappedKey, MIN_CIPHERTEXT_BYTES, MAX_WRAPPED_KEY_BYTES);
        Set<UUID> holders = new HashSet<>();
        for (Share share : shareList) {
            requireSize("shares", share.sealedShare(), 1, MAX_SEALED_SHARE_BYTES);
            holders.add(share.personId());
        }
        if (n != shareList.size() || holders.size() != n || k > n || ("copy".equals(scheme) != (k == 1))) {
            throw ApiException.invalid("Invalid value: k, n, scheme, shares.");
        }
        Map<UUID, byte[]> recipients = new HashMap<>();
        for (NamedRecipient recipient : named) {
            if (recipient.publicKey().length != 32
                    || recipients.put(recipient.personId(), recipient.publicKey()) != null) {
                throw ApiException.invalid("Invalid value: recipients.");
            }
        }
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        Instant now = clock.now();
        CapsuleRepository.CapsuleRow capsule = find(ownerId, capsuleId);
        if (uploadId != null) {
            if (keyVersion != capsule.keyVersion() + 1) {
                throw ApiException.conflict(CapsuleCodes.STALE_VERSION, null);
            }
            FileStorage.ContentRow pending = contents.findPending(capsuleId)
                    .filter(row -> row.id().equals(uploadId) && row.keyVersion() == keyVersion
                            && row.expiresAt().isAfter(now))
                    .orElseThrow(() -> ApiException.conflict(CapsuleCodes.STALE_UPLOAD, null));
            requireShares(ownerId, k, holders);
            contents.commit(capsuleId, pending.id());
        } else {
            if (keyVersion == capsule.keyVersion() + 1) {
                throw ApiException.invalid("Invalid value: uploadId.");
            }
            if (keyVersion != capsule.keyVersion()) {
                throw ApiException.conflict(CapsuleCodes.STALE_VERSION, null);
            }
            phase.requireNoRekey(ownerId);
            requireShares(ownerId, k, holders);
        }
        if (!sameKeys(recipients, recipientsOf(capsule, trust.verifiedRecipients(ownerId)))) {
            throw ApiException.conflict(CapsuleCodes.SHARES_MISMATCH, null);
        }
        Map<UUID, byte[]> verified = trust.verifiedTrustedPersons(ownerId);
        List<ShareVault.SealedShare> sealed = new ArrayList<>();
        for (Share share : shareList) {
            sealed.add(new ShareVault.SealedShare(share.personId(), verified.get(share.personId()),
                    share.sealedShare()));
        }
        capsules.commit(capsuleId, keyVersion, encryptedTitle, ownerWrappedKey, now);
        shares.replace(capsuleId, keyVersion, k, scheme, sealed, recipients, now);
        events.publishEvent(new SharesCommitted(ownerId));
    }

    // k is the owner's setting; every holder is a trusted person with a VERIFIED key, and every such person holds one.
    private void requireShares(UUID ownerId, int k, Set<UUID> holders) {
        if (k != trust.k(ownerId)) {
            throw ApiException.conflict(CapsuleCodes.SHARES_MISMATCH, null);
        }
        Set<UUID> trusted = trust.trustedPersons(ownerId);
        Map<UUID, byte[]> verified = trust.verifiedTrustedPersons(ownerId);
        for (UUID holder : holders) {
            if (!trusted.contains(holder)) {
                throw ApiException.conflict(CapsuleCodes.SHARES_MISMATCH, null);
            }
            if (!verified.containsKey(holder)) {
                throw ApiException.conflict(CapsuleCodes.KEY_NOT_VERIFIED, null);
            }
        }
        if (!holders.equals(verified.keySet())) {
            throw ApiException.conflict(CapsuleCodes.SHARES_MISMATCH, null);
        }
    }

    private List<CapsuleView> views(UUID ownerId, List<CapsuleRepository.CapsuleRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        int k = trust.k(ownerId);
        Map<UUID, byte[]> verified = trust.verifiedTrustedPersons(ownerId);
        Map<UUID, byte[]> recipients = trust.verifiedRecipients(ownerId);
        Map<UUID, ShareVault.ShareSetState> sets = shares.find(rows.stream().map(CapsuleRepository.CapsuleRow::id)
                .toList());
        return rows.stream().map(row -> new CapsuleView(row, ready(row, sets.get(row.id()), k, verified,
                recipientsOf(row, recipients)))).toList();
    }

    /**
     * Ready when the shares of the current version use k, go exactly to the VERIFIED keys of today and name exactly the
     * recipients of the capsule with theirs.
     */
    static boolean ready(CapsuleRepository.CapsuleRow capsule, ShareVault.@Nullable ShareSetState set, int k,
            Map<UUID, byte[]> verified, Map<UUID, byte[]> recipients) {
        return capsule.keyVersion() >= 1 && set != null && set.keyVersion() == capsule.keyVersion() && set.k() == k
                && set.n() == set.sealedTo().size() && sameKeys(set.sealedTo(), verified)
                && sameKeys(set.recipients(), recipients);
    }

    private static boolean sameKeys(Map<UUID, byte[]> some, Map<UUID, byte[]> others) {
        return some.keySet().equals(others.keySet()) && some.entrySet().stream()
                .allMatch(e -> MessageDigest.isEqual(e.getValue(), others.get(e.getKey())));
    }

    private static Map<UUID, byte[]> recipientsOf(CapsuleRepository.CapsuleRow capsule, Map<UUID, byte[]> verified) {
        return capsule.recipientIds().stream().filter(verified::containsKey)
                .collect(Collectors.toMap(Function.identity(), verified::get));
    }

    private CapsuleRepository.CapsuleRow find(UUID ownerId, UUID capsuleId) {
        return capsules.find(ownerId, capsuleId, clock.now()).orElseThrow(ApiException::notFound);
    }

    // A person who declined cannot be added; one that the capsule already has may stay until the owner removes them.
    private void requireRecipients(UUID ownerId, Set<UUID> recipientIds, List<UUID> current) {
        if (recipientIds.isEmpty() || !trust.areRecipients(ownerId, recipientIds, current)) {
            throw ApiException.invalid("Invalid value: recipientIds.");
        }
    }

    private static void requireSize(String field, byte[] value, int min, int max) {
        if (value.length < min || value.length > max) {
            throw ApiException.invalid("Invalid value: " + field + ".");
        }
    }

    // Copies at most MAX_CIPHERTEXT_BYTES; one byte more is 413.
    private static int copy(InputStream body, Path file) throws IOException {
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = body; OutputStream out = Files.newOutputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_CIPHERTEXT_BYTES) {
                    throw tooLarge();
                }
                out.write(buffer, 0, read);
            }
        }
        return (int) total;
    }

    private static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, ProblemCodes.TOO_LARGE, null);
    }
}
