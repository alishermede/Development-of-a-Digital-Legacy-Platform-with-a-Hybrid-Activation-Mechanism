package kz.dlp.telegram;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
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

    FileExportController(FileExports exports, RateLimiter limiter) {
        this.exports = exports;
        this.limiter = limiter;
    }

    @PostMapping(value = ROOT, consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<FileExports.Created> create(HttpServletRequest request) throws IOException {
        long user = CurrentTelegramUser.get().getPrincipal();
        limiter.acquire(LIMIT, Long.toString(user));
        FileExports.Created result = exports.create(user, request.getInputStream(), request.getContentLengthLong());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(result);
    }

    @GetMapping(value = ROOT + "/{token}", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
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
