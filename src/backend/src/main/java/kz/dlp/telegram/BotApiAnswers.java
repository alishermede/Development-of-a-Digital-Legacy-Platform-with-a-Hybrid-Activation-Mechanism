package kz.dlp.telegram;

import java.io.InterruptedIOException;
import java.time.Duration;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.DeliveryResult.Category;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

/** Turns a failed call of the Bot API into a {@link DeliveryResult}. */
final class BotApiAnswers {

    private BotApiAnswers() {
    }

    static DeliveryResult failure(TelegramApiException failed) {
        if (failed instanceof TelegramApiRequestException refused && refused.getErrorCode() != null) {
            return refusal(refused);
        }
        for (Throwable cause = failed; cause != null; cause = cause.getCause()) {
            // OkHttp ends a call at its time limit with an InterruptedIOException.
            if (cause instanceof InterruptedIOException) {
                return DeliveryResult.transientFailure(Category.TIMEOUT);
            }
        }
        return DeliveryResult.transientFailure(Category.NETWORK);
    }

    private static DeliveryResult refusal(TelegramApiRequestException refused) {
        int code = refused.getErrorCode();
        if (code == 429) {
            Integer seconds = refused.getParameters() == null ? null : refused.getParameters().getRetryAfter();
            return DeliveryResult.rateLimited(seconds == null ? null : Duration.ofSeconds(seconds));
        }
        if (code >= 500) {
            return DeliveryResult.transientFailure(Category.PROVIDER_ERROR);
        }
        return DeliveryResult.permanentFailure(switch (code) {
            case 401, 404 -> Category.NOT_CONFIGURED;
            case 403 -> Category.BLOCKED;
            default -> Category.REJECTED;
        });
    }
}
