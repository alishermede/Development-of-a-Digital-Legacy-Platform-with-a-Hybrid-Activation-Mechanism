package kz.dlp.telegramcompat;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.webhook.starter.SpringTelegramWebhookBot;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.autoconfigure.exclude="
                + "org.telegram.telegrambots.longpolling.starter.TelegramBotStarterConfiguration")
class WebhookTest {

    static final String SECRET = "test-secret";

    @TestConfiguration
    static class Config {
        @Bean
        SpringTelegramWebhookBot starterBot() {
            return SpringTelegramWebhookBot.builder()
                    .botPath("compat-bot")
                    .updateHandler(update -> SendMessage.builder()
                            .chatId(update.getMessage().getChatId())
                            .text("Contact received")
                            .build())
                    .setWebhook(() -> { })
                    .deleteWebhook(() -> { })
                    .build();
        }

        // Classes nested in a test class are not component-scanned.
        @Bean
        ContractStyleWebhook contractStyleWebhook(JsonMapper mapper) {
            return new ContractStyleWebhook(mapper);
        }
    }

    /** Shape of an implementation of the generated TelegramApi: Object body, secret header check. */
    @RestController
    static class ContractStyleWebhook {
        final List<Update> received = new CopyOnWriteArrayList<>();
        private final JsonMapper mapper;

        ContractStyleWebhook(JsonMapper mapper) {
            this.mapper = mapper;
        }

        @PostMapping("/api/v1/telegram/webhook")
        ResponseEntity<Void> telegramWebhook(
                @RequestHeader(name = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret,
                @RequestBody Object body) {
            if (secret == null || !MessageDigest.isEqual(
                    secret.getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8))) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            }
            received.add(mapper.convertValue(body, Update.class));
            return ResponseEntity.ok().build();
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    ContractStyleWebhook contractStyleWebhook;

    @Test
    void webhookStarterDeserializesUpdateAndSerializesReply() throws Exception {
        HttpResponse<String> response = post("/compat-bot", FakeBotApi.CONTACT_UPDATE, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"method\":\"sendmessage\"").contains("\"chat_id\":\"111\"");
    }

    @Test
    void contractStyleEndpointChecksSecretAndReadsUpdate() throws Exception {
        assertThat(post("/api/v1/telegram/webhook", FakeBotApi.CALLBACK_UPDATE, null).statusCode()).isEqualTo(401);
        assertThat(post("/api/v1/telegram/webhook", FakeBotApi.CALLBACK_UPDATE, "wrong").statusCode()).isEqualTo(401);

        assertThat(post("/api/v1/telegram/webhook", FakeBotApi.CONTACT_UPDATE, SECRET).statusCode()).isEqualTo(200);
        assertThat(post("/api/v1/telegram/webhook", FakeBotApi.CALLBACK_UPDATE, SECRET).statusCode()).isEqualTo(200);
        assertThat(contractStyleWebhook.received).hasSize(2);
        Update contact = contractStyleWebhook.received.get(0);
        assertThat(contact.getMessage().getContact().getUserId()).isEqualTo(contact.getMessage().getFrom().getId());
        assertThat(contractStyleWebhook.received.get(1).getCallbackQuery().getMessage().getChatId()).isEqualTo(111L);
    }

    private HttpResponse<String> post(String path, String json, String secret) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (secret != null) {
            request.header("X-Telegram-Bot-Api-Secret-Token", secret);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
