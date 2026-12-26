package kz.dlp.telegram;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import kz.dlp.activation.Release;
import kz.dlp.shared.error.ApiException;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.json.JsonMapper;
import kz.dlp.shared.security.CurrentTelegramUser;
import kz.dlp.shared.security.RateLimiter;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.Resource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** The browser receives only ciphertext, authenticated by a short-lived random capability. */
@RestController
class FileExportController {
    private static final String ROOT = "/api/v1/mini/file-exports";
    private static final RateLimiter.Limit LIMIT =
            new RateLimiter.Limit("file-export", 6, Duration.ofMinutes(1));
    private final FileExports exports;
    private final RateLimiter limiter;
    private final Release release;
    private final Duration uploadTimeout;

    FileExportController(FileExports exports, RateLimiter limiter, Release release,
            @Value("${dl.file-exports.upload-timeout:2m}") Duration uploadTimeout) {
        this.exports = exports;
        this.limiter = limiter;
        this.release = release;
        if (uploadTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("Export upload timeout must be positive");
        }
        this.uploadTimeout = uploadTimeout;
    }

    @PostMapping(value = ROOT, consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    void create(HttpServletRequest request, HttpServletResponse response) throws IOException {
        long user = CurrentTelegramUser.get().getPrincipal();
        limiter.acquire(LIMIT, Long.toString(user));
        if (release.recipientCapsules(user).stream().noneMatch(Release.RecipientCapsule::available)) {
            throw ApiException.forbidden("EXPORT_NOT_ALLOWED");
        }
        FileExports.Upload upload = exports.begin(user, request.getContentLengthLong());
        try {
            AsyncContext context = request.startAsync();
            context.setTimeout(uploadTimeout.toMillis());
            UploadRequest reading = new UploadRequest(context, response, request.getInputStream(), upload);
            context.addListener(reading);
            request.getInputStream().setReadListener(reading);
        } catch (RuntimeException | IOException error) {
            upload.close();
            throw error;
        }
    }

    /** No thread blocks on a silent sender. The servlet timeout covers the entire upload, not each read. */
    private static final class UploadRequest implements ReadListener, AsyncListener {
        private static final JsonMapper JSON = JsonMapper.builder().build();
        private final AsyncContext context;
        private final HttpServletResponse response;
        private final ServletInputStream input;
        private final FileExports.Upload upload;
        private final byte[] buffer = new byte[64 * 1024];
        private boolean done;

        UploadRequest(AsyncContext context, HttpServletResponse response, ServletInputStream input,
                FileExports.Upload upload) {
            this.context = context; this.response = response; this.input = input; this.upload = upload;
        }

        @Override public synchronized void onDataAvailable() throws IOException {
            try {
                while (!done && input.isReady() && !input.isFinished()) {
                    int count = input.read(buffer);
                    if (count < 0) break;
                    if (count == 0) return;
                    upload.write(buffer, count);
                }
            } catch (ApiException error) { fail(error.getStatusCode().value(), error.code()); }
        }

        @Override public synchronized void onAllDataRead() throws IOException {
            if (done) return;
            try {
                FileExports.Created created = upload.finish();
                respond(201, Map.of("token", created.token(), "expiresAt", created.expiresAt().toString()));
            } catch (ApiException error) { fail(error.getStatusCode().value(), error.code()); }
        }

        private void fail(int status, String code) throws IOException {
            respond(status, Map.of("type", "about:blank", "title", "File export failed", "status", status,
                    "code", code));
        }

        private void respond(int status, Map<String, ?> body) throws IOException {
            if (done) return;
            done = true;
            upload.close();
            try {
                response.setStatus(status);
                response.setHeader("Cache-Control", "no-store");
                response.setContentType(status == 201 ? "application/json" : "application/problem+json");
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write(JSON.writeValueAsString(body));
            } finally { context.complete(); }
        }

        @Override public synchronized void onTimeout(AsyncEvent event) throws IOException {
            fail(408, "UPLOAD_TIMEOUT");
        }
        @Override public synchronized void onError(Throwable error) {
            if (done) return;
            done = true;
            upload.close();
            context.complete();
        }
        @Override public void onError(AsyncEvent event) { onError(event.getThrowable()); }
        @Override public void onComplete(AsyncEvent event) { upload.close(); }
        @Override public void onStartAsync(AsyncEvent event) { }
    }

    @GetMapping(ROOT + "/{token}")
    ResponseEntity<Resource> download(@PathVariable String token) throws IOException {
        FileExports.Download download = exports.take(token);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .contentLength(download.size()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(new InputStreamResource(download.stream()));
    }

    @RequestMapping(value = ROOT + "/{token}", method = RequestMethod.HEAD)
    ResponseEntity<Void> head(@PathVariable String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentLength(exports.size(token)).build();
    }

    @DeleteMapping(ROOT + "/{token}")
    ResponseEntity<Void> discard(@PathVariable String token) {
        exports.discard(token);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
