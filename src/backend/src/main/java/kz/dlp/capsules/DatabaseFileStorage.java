package kz.dlp.capsules;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.support.SqlBinaryValue;
import org.springframework.stereotype.Repository;

/**
 * {@link FileStorage} in the table {@code capsule_content} (section 5.2). An upload is written from a stream with its
 * length; a download reads slices of 1 MiB, each in its own short query, so a slow client never keeps a database
 * connection (ADR 0005, check 1). The column is stored outside the row and uncompressed, so a slice fetches only its
 * own chunks.
 */
@Repository
class DatabaseFileStorage implements FileStorage {

    static final int SLICE_BYTES = 1024 * 1024;

    private final JdbcClient jdbc;

    DatabaseFileStorage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertPending(UUID id, UUID capsuleId, int keyVersion, InputStream content, int size, Instant now,
            Instant expiresAt) {
        jdbc.sql("""
                insert into capsule_content (id, capsule_id, key_version, content, size_bytes, committed, created_at,
                                             expires_at)
                values (?, ?, ?, ?, ?, false, ?, ?)""")
                .params(id, capsuleId, keyVersion, new SqlBinaryValue(content, size), size, utc(now), utc(expiresAt))
                .update();
    }

    @Override
    public Optional<ContentRow> findPending(UUID capsuleId) {
        return find(capsuleId, false);
    }

    @Override
    public Optional<ContentRow> findCommitted(UUID capsuleId) {
        return find(capsuleId, true);
    }

    @Override
    public void deletePending(UUID capsuleId) {
        jdbc.sql("delete from capsule_content where capsule_id = ? and not committed").param(capsuleId).update();
    }

    @Override
    public int deleteExpired(Instant now) {
        return jdbc.sql("delete from capsule_content where not committed and expires_at <= ?").param(utc(now))
                .update();
    }

    @Override
    public void commit(UUID capsuleId, UUID uploadId) {
        jdbc.sql("delete from capsule_content where capsule_id = ? and committed").param(capsuleId).update();
        jdbc.sql("update capsule_content set committed = true, expires_at = null where id = ?").param(uploadId)
                .update();
    }

    @Override
    public InputStream open(UUID contentId, int size) {
        return new InputStream() {

            private byte[] slice = new byte[0];
            private int position;
            private int offset;

            @Override
            public int read() throws IOException {
                if (!fill()) {
                    return -1;
                }
                return slice[position++] & 0xff;
            }

            @Override
            public int read(byte[] buffer, int from, int length) throws IOException {
                if (length == 0) {
                    return 0;
                }
                if (!fill()) {
                    return -1;
                }
                int count = Math.min(length, slice.length - position);
                System.arraycopy(slice, position, buffer, from, count);
                position += count;
                return count;
            }

            private boolean fill() throws IOException {
                if (position < slice.length) {
                    return true;
                }
                if (offset >= size) {
                    return false;
                }
                int length = Math.min(SLICE_BYTES, size - offset);
                // substring counts from 1.
                slice = jdbc.sql("select substring(content from ? for ?) from capsule_content where id = ?")
                        .params((int) offset + 1, length, contentId).query(byte[].class).optional()
                        .orElseThrow(() -> new IOException("The content was replaced during the download"));
                if (slice.length != length) {
                    throw new IOException("The content was replaced during the download");
                }
                position = 0;
                offset += length;
                return true;
            }
        };
    }

    private Optional<ContentRow> find(UUID capsuleId, boolean committed) {
        return jdbc.sql("""
                select id, key_version, size_bytes, committed, expires_at from capsule_content
                 where capsule_id = ? and committed = ?""")
                .params(capsuleId, committed)
                .query((rs, row) -> {
                    OffsetDateTime expires = rs.getObject("expires_at", OffsetDateTime.class);
                    return new ContentRow(rs.getObject("id", UUID.class), rs.getInt("key_version"),
                            rs.getInt("size_bytes"), rs.getBoolean("committed"),
                            expires == null ? Instant.MAX : expires.toInstant());
                })
                .optional();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
