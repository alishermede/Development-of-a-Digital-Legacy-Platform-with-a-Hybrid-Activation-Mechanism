package kz.dlp.telegram;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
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

    private static final Logger LOG = LoggerFactory.getLogger(BotApiGateway.class);

    private final @Nullable OkHttpTelegramClient client;

    BotApiGateway(@Value("${dl.telegram.bot-token:}") String botToken) {
        this.client = BotTokens.usable(botToken) ? new OkHttpTelegramClient(botToken) : null;
    }

    @Override
    public void send(SendMessage message) {
        if (client == null) {
            return;
        }
        try {
            client.execute(message);
        } catch (TelegramApiRequestException refused) {
            LOG.warn("Telegram did not accept a message: error {}", refused.getErrorCode());
        } catch (TelegramApiException failed) {
            LOG.warn("Telegram did not accept a message: {}", failed.getClass().getSimpleName());
        }
    }
}
