package kz.dlp.activation;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import kz.dlp.contract.api.CheckinsApi;
import kz.dlp.contract.model.CheckInAnswer;
import kz.dlp.contract.model.CheckInPage;
import kz.dlp.shared.security.RateLimiter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/**
 * The check-in page of the SMS link (FR-ACT-16): opening it changes nothing; only its button answers. Answers are
 * limited per client address, because the page needs no login.
 */
@RestController
class CheckInController implements CheckinsApi {

    static final RateLimiter.Limit ANSWERS = new RateLimiter.Limit("check-in-answer", 30, Duration.ofHours(1));

    private final ActivationEngine engine;
    private final RateLimiter limiter;
    private final HttpServletRequest request;

    CheckInController(ActivationEngine engine, RateLimiter limiter, HttpServletRequest request) {
        this.engine = engine;
        this.limiter = limiter;
        this.request = request;
    }

    @Override
    public ResponseEntity<CheckInPage> getCheckIn(String token) {
        ActivationEngine.Page page = engine.checkInPage(token);
        return ResponseEntity.ok(new CheckInPage(page.ownerName(), CheckInPage.StageEnum.fromValue(page.stage()),
                OffsetDateTime.ofInstant(page.expiresAt(), ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<CheckInAnswer> answerCheckIn(String token) {
        limiter.acquire(ANSWERS, request.getRemoteAddr());
        return ResponseEntity.ok(new CheckInAnswer(
                OffsetDateTime.ofInstant(engine.answerByLink(token), ZoneOffset.UTC)));
    }
}
