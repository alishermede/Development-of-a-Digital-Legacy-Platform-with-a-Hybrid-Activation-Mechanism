package kz.dlp.telegram;

import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.interfaces.BackOff;
import org.telegram.telegrambots.longpolling.util.TelegramOkHttpClientFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The library's polling application with a short pause after a failed request. Once an outage has lasted 15 minutes, the
 * library's own pause is 15 minutes, so a bot stayed silent long after the connection was back (found on the stand,
 * 23.12). The starter creates its own application only when there is none.
 */
@Configuration(proxyBeanMethods = false)
class BotPollingConfiguration {

    static final long FIRST_PAUSE_MILLIS = 500;
    static final long LONGEST_PAUSE_MILLIS = 5_000;

    @Bean
    TelegramBotsLongPollingApplication telegramBotsApplication() {
        return new TelegramBotsLongPollingApplication(JsonMapper::new,
                new TelegramOkHttpClientFactory.DefaultOkHttpClientCreator(),
                Executors::newSingleThreadScheduledExecutor, ShortPauses::new);
    }

    /** 0.5, 1, 2, 4 seconds, then 5 seconds after every failure, however long the outage lasts. */
    static final class ShortPauses implements BackOff {

        private final AtomicLong next = new AtomicLong(FIRST_PAUSE_MILLIS);

        @Override
        public void reset() {
            next.set(FIRST_PAUSE_MILLIS);
        }

        @Override
        public long nextBackOffMillis() {
            return next.getAndUpdate(pause -> Math.min(pause * 2, LONGEST_PAUSE_MILLIS));
        }
    }
}
