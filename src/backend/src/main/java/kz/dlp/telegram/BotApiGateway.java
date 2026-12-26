package kz.dlp.telegram;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import java.io.Serializable;
import java.time.Duration;
import java.util.function.Function;
import kz.dlp.notifications.DeliveryResult;
import okhttp3.OkHttpClient;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.botapimethods.BotApiMethod;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

/**
 * {@link TelegramGateway} through the Bot API with {@code telegrambots-client}. Without a usable bot token nothing is
 * sent. A message Telegram does not accept is logged with its error code only: the text and the chat stay out of the
 * log (NFR-SEC-07).
 */
@Component
class BotApiGateway implements TelegramGateway {

    /** A check-in step waits for the answer, so a call takes at most 5 seconds. */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(BotApiGateway.class);

    private final @Nullable OkHttpTelegramClient client;

    BotApiGateway(@Value("${dl.telegram.bot-token:}") String botToken) {
        this.client = BotTokens.usable(botToken)
                ? new OkHttpTelegramClient(new OkHttpClient.Builder().callTimeout(CALL_TIMEOUT).build(), botToken)
                : null;
    }

    @Override
    public DeliveryResult send(SendMessage message) {
        return call(message, sent -> String.valueOf(sent.getMessageId()));
    }

    @Override
    public void answer(AnswerCallbackQuery answer) {
        call(answer, done -> null);
    }

    private <T extends Serializable> DeliveryResult call(BotApiMethod<T> method,
            Function<T, @Nullable String> messageId) {
        if (client == null) {
            return DeliveryResult.permanentFailure(DeliveryResult.Category.NOT_CONFIGURED);
        }
        try {
            return DeliveryResult.accepted(messageId.apply(client.execute(method)));
        } catch (TelegramApiRequestException refused) {
            LOG.warn("Telegram did not accept a request: error {}", refused.getErrorCode());
            return BotApiAnswers.failure(refused);
        } catch (TelegramApiException failed) {
            LOG.warn("Telegram did not accept a request: {}", failed.getClass().getSimpleName());
            return BotApiAnswers.failure(failed);
        }
    }
}
