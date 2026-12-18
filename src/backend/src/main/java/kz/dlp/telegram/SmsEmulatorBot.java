package kz.dlp.telegram;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.api.objects.Update;

/**
 * Long polling of the SMS emulator bot, next to the main bot's ({@link LongPollingBot}). On when its token is usable
 * and {@code dl.telegram.long-polling} is true; tests switch it off.
 */
@Component
@Conditional(SmsEmulatorBot.Polling.class)
class SmsEmulatorBot implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {

    private final String botToken;
    private final SmsEmulator emulator;

    SmsEmulatorBot(@Value("${dl.sms.emulator.bot-token}") String botToken, SmsEmulator emulator) {
        this.botToken = botToken;
        this.emulator = emulator;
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
        emulator.handle(update);
    }

    static final class Polling implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return context.getEnvironment().getProperty("dl.telegram.long-polling", Boolean.class, true)
                    && BotTokens.usable(context.getEnvironment().getProperty("dl.sms.emulator.bot-token"));
        }
    }
}
