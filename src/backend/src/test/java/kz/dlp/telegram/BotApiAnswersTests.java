package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import kz.dlp.notifications.DeliveryResult;
import kz.dlp.notifications.DeliveryResult.Category;
import kz.dlp.notifications.DeliveryResult.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.telegram.telegrambots.meta.api.objects.ApiResponse;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import tools.jackson.databind.json.JsonMapper;

/** Which refusals of the Bot API are worth another attempt (section 13.3). */
class BotApiAnswersTests {

    @ParameterizedTest
    @CsvSource({"400, PERMANENT, REJECTED", "401, PERMANENT, NOT_CONFIGURED", "403, PERMANENT, BLOCKED",
            "429, TRANSIENT, RATE_LIMITED", "500, TRANSIENT, PROVIDER_ERROR", "502, TRANSIENT, PROVIDER_ERROR"})
    void aRefusalIsFinalUnlessTelegramItselfIsInTrouble(int code, Outcome outcome, Category category) {
        DeliveryResult result = BotApiAnswers.failure(refusal(code, ""));
        assertThat(result.outcome()).isEqualTo(outcome);
        assertThat(result.category()).isEqualTo(category);
        assertThat(result.providerMessageId()).isNull();
        assertThat(result.retryAfter()).isNull();
    }

    @Test
    void theTimeTelegramAskedForIsKept() {
        assertThat(BotApiAnswers.failure(refusal(429, ",\"parameters\":{\"retry_after\":90}")).retryAfter())
                .isEqualTo(Duration.ofSeconds(90));
    }

    @Test
    void noAnswerIsATimeoutOrAnUnreachableProvider() {
        assertThat(BotApiAnswers.failure(new TelegramApiException(new InterruptedIOException("timeout"))))
                .isEqualTo(DeliveryResult.transientFailure(Category.TIMEOUT));
        assertThat(BotApiAnswers.failure(new TelegramApiException(new IOException("no route"))))
                .isEqualTo(DeliveryResult.transientFailure(Category.NETWORK));
    }

    private static TelegramApiRequestException refusal(int code, String more) {
        return new TelegramApiRequestException("refused", JsonMapper.builder().build().readValue(
                "{\"ok\":false,\"error_code\":" + code + ",\"description\":\"no\"" + more + "}", ApiResponse.class));
    }
}
