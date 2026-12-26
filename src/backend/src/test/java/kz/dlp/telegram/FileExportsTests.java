package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import kz.dlp.shared.clock.MutableSecurityClock;
import kz.dlp.shared.error.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class FileExportsTests {
    private final MutableSecurityClock clock = new MutableSecurityClock(Instant.parse("2026-12-24T00:00:00Z"));
    private final FileExports exports = new FileExports(clock, 100, 2);
    private final byte[] ciphertext = new byte[40];

    @AfterEach
    void close() { exports.destroy(); }

    @Test
    void canReadExactlyOnceAndHeadDoesNotConsume() throws Exception {
        FileExports.Created ticket = create(1);
        assertThat(ticket.token()).matches("[A-Za-z0-9_-]{43}");
        assertThat(ticket.expiresAt()).isEqualTo(clock.now().plus(FileExports.LIFETIME));
        assertThat(exports.size(ticket.token())).isEqualTo(40);
        assertThat(read(ticket.token())).containsExactly(ciphertext);
        assertThatThrownBy(() -> exports.take(ticket.token())).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void newExportReplacesOnlyTheSameUsersPreviousOne() throws Exception {
        FileExports.Created old = create(1);
        FileExports.Created newer = create(1);
        FileExports.Created other = create(2);
        assertThatThrownBy(() -> exports.take(old.token())).isInstanceOf(ApiException.class);
        assertThat(read(newer.token())).hasSize(40);
        assertThat(read(other.token())).hasSize(40);
    }

    @Test
    void replacementReusesItsSlotWhenTheRelayIsFull() throws Exception {
        FileExports.Created old = create(1);
        FileExports.Created other = create(2);
        FileExports.Created newer = create(1);
        assertThatThrownBy(() -> exports.take(old.token())).isInstanceOf(ApiException.class);
        assertThat(read(other.token())).hasSize(40);
        assertThat(read(newer.token())).hasSize(40);
    }

    @Test
    void cancellingAPartialUploadReleasesItsSlotAndCannotPublishLater() throws Exception {
        FileExports.Upload partial = exports.begin(1, -1);
        partial.write(ciphertext, 10);
        create(2);
        assertThatThrownBy(() -> exports.begin(3, -1)).isInstanceOf(ApiException.class);
        partial.close();
        partial.close();
        assertThatThrownBy(partial::finish).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> partial.write(ciphertext, 1)).isInstanceOf(IOException.class);
        assertThat(create(3).token()).isNotBlank();
    }

    @Test
    void expiresAtTheRealTimeBoundaryAndReleasesCapacity() throws Exception {
        FileExports.Created first = create(1);
        create(2);
        assertThatThrownBy(() -> create(3)).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatusCode().value()).isEqualTo(429);
        clock.tick(FileExports.LIFETIME);
        assertThatThrownBy(() -> exports.take(first.token())).isInstanceOf(ApiException.class);
        assertThat(create(3).token()).isNotBlank();
    }

    @Test
    void limitsUnknownLengthUploadsAndReleasesSlotAfterAFailure() throws Exception {
        assertThatThrownBy(() -> exports.create(1, new ByteArrayInputStream(new byte[101]), -1))
                .isInstanceOf(ApiException.class).extracting(e -> ((ApiException) e).getStatusCode().value()).isEqualTo(413);
        assertThatThrownBy(() -> exports.create(1, new ByteArrayInputStream(new byte[28]), -1))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> exports.create(1, new InputStream() {
            @Override public int read() throws IOException { throw new IOException("test disconnect"); }
        }, -1)).isInstanceOf(IOException.class);
        assertThat(create(1).token()).isNotBlank();
    }

    @Test
    void discardAndUnknownTokensNeverReturnBytes() throws Exception {
        FileExports.Created first = create(1);
        exports.discard(first.token());
        exports.discard(first.token());
        assertThatThrownBy(() -> exports.take(first.token())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> exports.take("A".repeat(43))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> exports.take("short")).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatusCode().value()).isEqualTo(422);
    }

    @Test
    void rejectsDeclaredOversizeBeforeReadingTheStream() {
        assertThatThrownBy(() -> exports.create(1, new InputStream() {
            @Override public int read() { throw new AssertionError("must not read"); }
        }, 101)).isInstanceOf(ApiException.class);
    }

    private FileExports.Created create(long user) throws IOException {
        return exports.create(user, new ByteArrayInputStream(ciphertext), ciphertext.length);
    }

    private byte[] read(String token) throws IOException {
        try (FileExports.Download download = exports.take(token)) { return download.stream().readAllBytes(); }
    }
}
