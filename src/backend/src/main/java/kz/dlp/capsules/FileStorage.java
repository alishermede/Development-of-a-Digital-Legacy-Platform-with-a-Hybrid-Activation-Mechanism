package kz.dlp.capsules;

import java.io.InputStream;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Encrypted capsule content (section 5.2): the committed container of the current key version and at most one
 * pending upload of the next version per capsule. Content is never read together with the capsule and never held in
 * memory as a whole. Today it lives in PostgreSQL ({@link DatabaseFileStorage}); an S3-compatible storage can take
 * its place without changing the rest of the module. Callers hold the owner lock for every change.
 */
interface FileStorage {

    /** The content of a capsule: its ID (the uploadId of a pending upload), key version and size. */
    record ContentRow(UUID id, int keyVersion, int sizeBytes, boolean committed, Instant expiresAt) {
    }

    /** Stores a pending upload from a stream of exactly {@code size} bytes. */
    void insertPending(UUID id, UUID capsuleId, int keyVersion, InputStream content, int size, Instant now,
            Instant expiresAt);

    Optional<ContentRow> findPending(UUID capsuleId);

    Optional<ContentRow> findCommitted(UUID capsuleId);

    /** Deletes the pending upload of a capsule: a new upload replaces it, so its uploadId stops working. */
    void deletePending(UUID capsuleId);

    /** Deletes pending uploads of every capsule that were not committed within 24 hours. */
    int deleteExpired(Instant now);

    /** Makes a pending upload the capsule's content and deletes the previous content, in the caller's transaction. */
    void commit(UUID capsuleId, UUID uploadId);

    /**
     * The committed content as a stream. If the content is replaced or deleted during the download, the stream fails;
     * the client then cannot decrypt the shortened ciphertext (AES-GCM) and downloads again.
     */
    InputStream open(UUID contentId, int size);
}
