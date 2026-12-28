package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.telegram.telegrambots.longpolling.BotSession;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.starter.TelegramBotStarterConfiguration;
import org.telegram.telegrambots.meta.TelegramUrl;
import org.telegram.telegrambots.meta.api.methods.updates.GetUpdates;

/** A bot answers again within seconds after a long outage of the network. */
class BotPollingConfigurationTests {

    @Test
    void theSessionsOfTheBotsUseTheShortPauses() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "{\"ok\":true,\"result\":true}".getBytes(StandardCharsets.UTF_8);
            boolean start = exchange.getRequestURI().getPath().endsWith("/deleteWebhook");
            exchange.sendResponseHeaders(start ? 200 : 502, start ? body.length : -1);
            if (start) {
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        TelegramUrl url = TelegramUrl.builder().schema("http").host("127.0.0.1").port(server.getAddress().getPort())
                .build();
        try {
            new ApplicationContextRunner().withPropertyValues("telegrambots.enabled=false")
                    .withConfiguration(AutoConfigurations.of(TelegramBotStarterConfiguration.class))
                    .withUserConfiguration(BotPollingConfiguration.class)
                    .run(context -> {
                        BotSession session = context.getBean(TelegramBotsLongPollingApplication.class)
                                .registerBot("1:test", () -> url, offset -> new GetUpdates(), updates -> { });

                        // No clock in it: the library's own pause changes with the length of the outage.
                        assertThat(session.getBackOff()).isInstanceOf(BotPollingConfiguration.ShortPauses.class);
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void thePauseGrowsToFiveSecondsAndStartsAgainAfterASuccess() {
        BotPollingConfiguration.ShortPauses pauses = new BotPollingConfiguration.ShortPauses();

        assertThat(LongStream.generate(pauses::nextBackOffMillis).limit(7))
                .containsExactly(500L, 1_000L, 2_000L, 4_000L, 5_000L, 5_000L, 5_000L);
        pauses.reset();
        assertThat(pauses.nextBackOffMillis()).isEqualTo(500);
    }
}
