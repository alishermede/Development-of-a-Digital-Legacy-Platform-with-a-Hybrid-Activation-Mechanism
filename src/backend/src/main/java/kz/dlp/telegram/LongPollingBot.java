package kz.dlp.telegram;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.objects.Update;

/**
 * Long polling in development (ADR 0004): the starter fetches updates and passes them, one at a time, to
 * {@link BotUpdates}. On when a usable bot token is set and {@code dl.telegram.long-polling} is true. Tests switch it
 * off, because only one process may poll a bot.
 */
@Component
@Conditional(BotTokens.Polling.class)
class LongPollingBot implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {

    private final String botToken;
    private final BotUpdates updates;

    LongPollingBot(@Value("${dl.telegram.bot-token}") String botToken, BotUpdates updates) {
        this.botToken = botToken;
        this.updates = updates;
    }

    @Override
    public String getBotToken() {
        return botToken;
    }

    @Override
    public LongPollingUpdateConsumer getUpdatesConsumer() {
        return this;
    }

    @Override
    public void consume(Update update) {
        updates.handle(update);
    }
}
