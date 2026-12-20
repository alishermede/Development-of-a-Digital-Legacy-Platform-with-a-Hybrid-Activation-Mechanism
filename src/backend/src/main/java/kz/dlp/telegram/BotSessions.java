package kz.dlp.telegram;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.starter.TelegramBotInitializer;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

/**
 * Starts the long polling bots in the background, so that the backend starts and serves the cabinet and the API while
 * Telegram is out of reach: no network yet, a laptop that wakes up, a blocked {@code api.telegram.org}.
 *
 * <p>The starter's own initializer registers the bots while the context starts, and one failed call to Telegram
 * stopped the whole backend (found on the stand, 19.12). This bean takes its place, because the starter creates its
 * initializer only when there is none. A bot that cannot start is tried again after 5, 10, 20 and 40 seconds, then
 * every 60 seconds, until it starts.
 */
@Component
@ConditionalOnProperty(prefix = "telegrambots", name = "enabled", havingValue = "true", matchIfMissing = true)
class BotSessions extends TelegramBotInitializer implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(BotSessions.class);

    private final TelegramBotsLongPollingApplication application;
    private final List<SpringLongPollingBot> bots;
    private final ScheduledExecutorService starts;
    private final Duration firstRetry;
    private final Duration lastRetry;

    @Autowired
    BotSessions(TelegramBotsLongPollingApplication application, ObjectProvider<SpringLongPollingBot> bots) {
        this(application, bots.orderedStream().toList(), Duration.ofSeconds(5), Duration.ofSeconds(60));
    }

    BotSessions(TelegramBotsLongPollingApplication application, List<SpringLongPollingBot> bots, Duration firstRetry,
            Duration lastRetry) {
        super(application, bots);
        this.application = application;
        this.bots = bots;
        this.firstRetry = firstRetry;
        this.lastRetry = lastRetry;
        this.starts = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("telegram-bot-start").daemon().factory());
    }

    /** Returns at once; the bots start on their own thread. */
    @Override
    public void afterPropertiesSet() {
        for (SpringLongPollingBot bot : bots) {
            starts.execute(() -> start(bot, firstRetry));
        }
    }

    private void start(SpringLongPollingBot bot, Duration retry) {
        String name = bot.getClass().getSimpleName();
        try {
            application.registerBot(bot.getBotToken(), bot.getUpdatesConsumer());
            log.info("The Telegram bot {} started", name);
        } catch (TelegramApiException | RuntimeException e) {
            // The library keeps the session whose start failed, and a second registration of the same token is
            // refused, so it goes first. Only the class of the cause is logged: a Bot API URL holds the token.
            try {
                application.unregisterBot(bot.getBotToken());
            } catch (TelegramApiException | RuntimeException ignored) {
                // Nothing was registered.
            }
            log.warn("The Telegram bot {} did not start ({}); trying again in {} s", name,
                    NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName(), retry.toSeconds());
            Duration next = retry.multipliedBy(2).compareTo(lastRetry) > 0 ? lastRetry : retry.multipliedBy(2);
            try {
                starts.schedule(() -> start(bot, next), retry.toMillis(), TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException stopped) {
                // The application is shutting down.
            }
        }
    }

    @Override
    public void destroy() {
        starts.shutdownNow();
    }
}
