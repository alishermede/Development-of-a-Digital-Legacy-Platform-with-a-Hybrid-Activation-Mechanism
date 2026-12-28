package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.telegram.telegrambots.longpolling.BotSession;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.starter.TelegramBotInitializer;
import org.telegram.telegrambots.longpolling.starter.TelegramBotStarterConfiguration;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

/** The backend starts while Telegram is out of reach, and the bots start once it answers. */
@ExtendWith(OutputCaptureExtension.class)
class BotSessionsTests {

    private static final String TOKEN = "123456:secret-token-of-the-test-bot";

    @Test
    void aBotThatCannotReachTelegramIsTriedAgainUntilItStarts(CapturedOutput output) throws Exception {
        UnreachableTelegram telegram = new UnreachableTelegram(3);
        BotSessions sessions = new BotSessions(telegram, List.of(new TestBot()), Duration.ofMillis(10),
                Duration.ofMillis(40));
        try {
            sessions.afterPropertiesSet();

            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (telegram.started.get() == 0 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertThat(telegram.started).hasValue(1);
            // Each failed start leaves a session behind in the library; it is removed before the next try.
            assertThat(telegram.calls).containsExactly("register", "unregister", "register", "unregister", "register",
                    "unregister", "register");
            assertThat(output).contains("The Telegram bot TestBot did not start (ConnectException)")
                    .contains("The Telegram bot TestBot started").doesNotContain(TOKEN);
        } finally {
            sessions.destroy();
        }
    }

    @Test
    void aStartThatFinishesDuringShutdownIsUndone(CapturedOutput output) throws Exception {
        SlowTelegram telegram = new SlowTelegram(false);
        BotSessions sessions = new BotSessions(telegram, List.of(new TestBot()), Duration.ofMillis(10),
                Duration.ofMillis(40));
        sessions.afterPropertiesSet();
        assertThat(telegram.entered.await(10, TimeUnit.SECONDS)).isTrue();

        Thread shutdown = Thread.ofPlatform().start(destroy(sessions));
        assertThat(telegram.interrupted.await(10, TimeUnit.SECONDS)).isTrue();
        telegram.release.countDown();
        shutdown.join(10_000);

        assertThat(sessions.awaitStopped(Duration.ofSeconds(10))).isTrue();
        assertThat(telegram.calls).containsExactly("register", "unregister");
        assertThat(output).doesNotContain("The Telegram bot TestBot started");
    }

    @Test
    void theShutdownWaitsForAStartInFlight() throws Exception {
        SlowTelegram telegram = new SlowTelegram(false);
        BotSessions sessions = new BotSessions(telegram, List.of(new TestBot()), Duration.ofMillis(10),
                Duration.ofMillis(40));
        sessions.afterPropertiesSet();
        assertThat(telegram.entered.await(10, TimeUnit.SECONDS)).isTrue();

        Thread shutdown = Thread.ofPlatform().start(() -> {
            destroy(sessions).run();
            telegram.calls.add("destroyed");
        });
        // The start ignores the interrupt and holds on: the shutdown must not return, or Spring would close the
        // library while the session is still being registered.
        assertThat(telegram.interrupted.await(10, TimeUnit.SECONDS)).isTrue();
        shutdown.join(300);
        assertThat(shutdown.isAlive()).isTrue();
        telegram.release.countDown();
        shutdown.join(10_000);

        assertThat(shutdown.isAlive()).isFalse();
        assertThat(telegram.calls).containsExactly("register", "unregister", "destroyed");
    }

    @Test
    void aStartThatFailsDuringShutdownIsNotTriedAgain(CapturedOutput output) throws Exception {
        SlowTelegram telegram = new SlowTelegram(true);
        BotSessions sessions = new BotSessions(telegram, List.of(new TestBot()), Duration.ofMillis(10),
                Duration.ofMillis(40));
        sessions.afterPropertiesSet();
        assertThat(telegram.entered.await(10, TimeUnit.SECONDS)).isTrue();

        Thread shutdown = Thread.ofPlatform().start(destroy(sessions));
        assertThat(telegram.interrupted.await(10, TimeUnit.SECONDS)).isTrue();
        telegram.release.countDown();
        shutdown.join(10_000);

        assertThat(sessions.awaitStopped(Duration.ofSeconds(10))).isTrue();
        assertThat(telegram.calls).containsExactly("register", "unregister");
        assertThat(output).doesNotContain("trying again");
    }

    @Test
    void theStarterUsesThisInitializerAndTheContextStartsWithoutTelegram() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TelegramBotStarterConfiguration.class))
                .withBean(TelegramBotsLongPollingApplication.class, () -> new UnreachableTelegram(Integer.MAX_VALUE))
                .withBean(TestBot.class)
                .withBean(BotSessions.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).getBeans(TelegramBotInitializer.class).hasSize(1)
                            .allSatisfy((name, bean) -> assertThat(bean).isInstanceOf(BotSessions.class));
                });
    }

    /** Spring's shutdown of the bean, for another thread: it waits for a start in flight. */
    private static Runnable destroy(BotSessions sessions) {
        return () -> {
            try {
                sessions.destroy();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    static final class TestBot implements SpringLongPollingBot {

        @Override
        public String getBotToken() {
            return TOKEN;
        }

        @Override
        public LongPollingUpdateConsumer getUpdatesConsumer() {
            return updates -> { };
        }
    }

    /**
     * Holds the start until the test releases it, ignoring the interrupt of the shutdown, then lets it succeed or
     * fail.
     */
    static final class SlowTelegram extends TelegramBotsLongPollingApplication {

        final List<String> calls = new CopyOnWriteArrayList<>();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch interrupted = new CountDownLatch(1);
        private final boolean fail;

        SlowTelegram(boolean fail) {
            this.fail = fail;
        }

        @Override
        public BotSession registerBot(String botToken, LongPollingUpdateConsumer updatesConsumer)
                throws TelegramApiException {
            calls.add("register");
            entered.countDown();
            boolean wasInterrupted = false;
            while (true) {
                try {
                    release.await();
                    break;
                } catch (InterruptedException e) {
                    wasInterrupted = true;
                    interrupted.countDown();
                }
            }
            if (wasInterrupted) {
                Thread.currentThread().interrupt();
            }
            if (fail) {
                throw new TelegramApiException("Unable to execute deleteWebhook method",
                        new ConnectException("Failed to connect to api.telegram.org"));
            }
            return null;
        }

        @Override
        public void unregisterBot(String botToken) {
            calls.add("unregister");
        }
    }

    /** Refuses the first {@code failures} starts like a closed network; the library keeps the failed session. */
    static final class UnreachableTelegram extends TelegramBotsLongPollingApplication {

        final List<String> calls = new CopyOnWriteArrayList<>();
        final AtomicInteger started = new AtomicInteger();
        private final int failures;
        private boolean registered;

        UnreachableTelegram(int failures) {
            this.failures = failures;
        }

        @Override
        public synchronized BotSession registerBot(String botToken, LongPollingUpdateConsumer updatesConsumer)
                throws TelegramApiException {
            calls.add("register");
            if (registered) {
                throw new TelegramApiException("Bot is already registered");
            }
            registered = true;
            if (calls.stream().filter("register"::equals).count() <= failures) {
                throw new TelegramApiException("Unable to execute deleteWebhook method",
                        new ConnectException("Failed to connect to api.telegram.org"));
            }
            started.incrementAndGet();
            return null;
        }

        @Override
        public synchronized void unregisterBot(String botToken) {
            calls.add("unregister");
            registered = false;
        }
    }
}
