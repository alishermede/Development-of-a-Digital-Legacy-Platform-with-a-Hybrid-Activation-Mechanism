package kz.dlp.telegram;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.error.ApiException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * A five-minute, one-read relay of opaque ciphertext to the recipient's browser. No key,
 * filename or plaintext is accepted. Temporary ciphertext files and concurrent uploads are bounded.
 * Restarting the process drops all exports; the recipient prepares a fresh one.
 */
@Component
class FileExports implements DisposableBean {
    static final int MAX_BYTES = 50_000_029;
    static final Duration LIFETIME = Duration.ofMinutes(5);
    private record Entry(long user, Path path, int size, Instant expiresAt) { }
    record Created(String token, Instant expiresAt) { }
    record Download(InputStream stream, int size) implements AutoCloseable {
        @Override public void close() throws IOException { stream.close(); }
    }

    private final SecurityClock clock;
    private final int maxBytes;
    private final int maxSlots;
    private final Map<String, Entry> entries = new HashMap<>();
    private final Set<Long> uploading = new HashSet<>();
    private final ScheduledExecutorService cleanup;
    private final Path directory;
    private boolean closed;

    @Autowired
    FileExports(SecurityClock clock) {
        this(clock, MAX_BYTES, 4);
    }

    FileExports(SecurityClock clock, int maxBytes, int maxSlots) {
        this.clock = clock;
        this.maxBytes = maxBytes;
        this.maxSlots = maxSlots;
        try { directory = Files.createTempDirectory("mura-file-exports-"); }
        catch (IOException error) { throw new UncheckedIOException(error); }
        cleanup = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("file-export-expiry").daemon().factory());
        cleanup.scheduleWithFixedDelay(this::expire, 30, 30, TimeUnit.SECONDS);
    }

    Created create(long user, InputStream input, long length) throws IOException {
        synchronized (this) {
            expire();
            if (length > maxBytes) throw tooLarge();
            if (uploading.contains(user) || entries.size() + uploading.size() >= maxSlots) {
                throw ApiException.rateLimited(Duration.ofSeconds(30));
            }
            uploading.add(user);
        }
        Path temporary = null;
        boolean stored = false;
        try {
            // Never use @RequestBody byte[]: its allocation would precede our size/capacity checks.
            temporary = Files.createTempFile(directory, "cipher-", ".bin");
            int size = 0;
            byte[] buffer = new byte[64 * 1024];
            try (var output = Files.newOutputStream(temporary)) {
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (count > maxBytes - size) throw tooLarge();
                    output.write(buffer, 0, count);
                    size += count;
                }
            }
            if (size < 29) throw ApiException.invalid("Encrypted export is too short.");
            synchronized (this) {
                if (closed) throw ApiException.notFound();
                expire();
                // Only the latest prepared export of one Telegram user stays live.
                entries.values().removeIf(entry -> {
                    if (entry.user() != user) return false;
                    delete(entry.path()); return true;
                });
                Tokens.Issued token = Tokens.issue();
                Instant expiresAt = clock.now().plus(LIFETIME);
                entries.put(Base64.getEncoder().encodeToString(token.hash()),
                        new Entry(user, temporary, size, expiresAt));
                stored = true;
                return new Created(token.value(), expiresAt);
            }
        } finally {
            if (!stored && temporary != null) delete(temporary);
            synchronized (this) { uploading.remove(user); }
        }
    }

    synchronized Download take(String token) throws IOException {
        expire();
        Entry entry = entries.remove(hash(token));
        if (entry == null) throw ApiException.notFound();
        try {
            return new Download(Files.newInputStream(entry.path(), StandardOpenOption.DELETE_ON_CLOSE), entry.size());
        } catch (IOException error) { delete(entry.path()); throw error; }
    }

    /** HEAD must not consume a download capability. */
    synchronized int size(String token) {
        expire();
        Entry entry = entries.get(hash(token));
        if (entry == null) throw ApiException.notFound();
        return entry.size();
    }

    synchronized void discard(String token) {
        Entry entry = entries.remove(hash(token));
        if (entry != null) delete(entry.path());
    }

    synchronized void expire() {
        Instant now = clock.now();
        entries.values().removeIf(entry -> {
            if (entry.expiresAt().isAfter(now)) return false;
            delete(entry.path()); return true;
        });
    }

    private static String hash(String token) {
        byte[] hash = Tokens.hash(token);
        if (hash == null) throw ApiException.invalid("Invalid export token.");
        return Base64.getEncoder().encodeToString(hash);
    }

    private static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "TOO_LARGE", null);
    }

    @Override
    public synchronized void destroy() {
        closed = true;
        cleanup.shutdownNow();
        entries.values().forEach(entry -> delete(entry.path()));
        entries.clear();
        delete(directory);
    }

    private static void delete(Path path) {
        try { Files.deleteIfExists(path); }
        catch (IOException ignored) { path.toFile().deleteOnExit(); }
    }
}
