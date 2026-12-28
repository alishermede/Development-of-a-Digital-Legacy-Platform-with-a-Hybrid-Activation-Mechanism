package kz.dlp.telegram;

import java.time.Duration;
import kz.dlp.notifications.DeliveryResult;
import okhttp3.OkHttpClient;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

/**
 * {@link SmsEmulatorTransport} through the Bot API with the emulator bot's token. Without a usable token nothing is
 * sent. A call takes at most 5 seconds, because an invitation waits for it. Like {@link BotApiGateway}, a refusal is
 * logged with its error code only (NFR-SEC-07).
 */
@Component
class SmsEmulatorBotApi implements SmsEmulatorTransport {

    static final Duration CALL_TIMEOUT = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(SmsEmulatorBotApi.class);

    private final @Nullable OkHttpTelegramClient client;

    SmsEmulatorBotApi(@Value("${dl.sms.emulator.bot-token:}") String botToken) {
        this.client = BotTokens.usable(botToken)
                ? new OkHttpTelegramClient(new OkHttpClient.Builder().callTimeout(CALL_TIMEOUT).build(), botToken)
                : null;
    }

    @Override
    public DeliveryResult send(SendMessage message) {
        if (client == null) {
            return DeliveryResult.permanentFailure(DeliveryResult.Category.NOT_CONFIGURED);
        }
        try {
            return DeliveryResult.accepted(String.valueOf(client.execute(message).getMessageId()));
        } catch (TelegramApiRequestException refused) {
            LOG.warn("Telegram did not accept an emulated SMS: error {}", refused.getErrorCode());
            return BotApiAnswers.failure(refused);
        } catch (TelegramApiException failed) {
            LOG.warn("Telegram did not accept an emulated SMS: {}", failed.getClass().getSimpleName());
            return BotApiAnswers.failure(failed);
        }
    }
}
