package kz.dlp.telegramcompat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;
import org.telegram.telegrambots.meta.TelegramUrl;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

@SpringBootTest(properties = "spring.autoconfigure.exclude="
        + "org.telegram.telegrambots.webhook.starter.TelegramBotStarterConfiguration")
class LongPollingStarterTest {

    static final FakeBotApi API = new FakeBotApi();

    @TestConfiguration
    static class Config {
        @Bean
        TelegramUrl telegramUrl() {
            return API.url();
        }

        @Bean
        RecordingBot recordingBot() {
            return new RecordingBot(new OkHttpTelegramClient("123:fake", API.url()));
        }
    }

    static class RecordingBot implements SpringLongPollingBot, LongPollingSingleThreadUpdateConsumer {
        final List<Update> updates = new CopyOnWriteArrayList<>();
        final List<Throwable> errors = new CopyOnWriteArrayList<>();
        final CountDownLatch received = new CountDownLatch(2);
        private final OkHttpTelegramClient client;

        RecordingBot(OkHttpTelegramClient client) {
            this.client = client;
        }

        @Override
        public String getBotToken() {
            return "123:fake";
        }

        @Override
        public LongPollingUpdateConsumer getUpdatesConsumer() {
            return this;
        }

        @Override
        public void consume(Update update) {
            updates.add(update);
            try {
                if (update.hasMessage() && update.getMessage().hasContact()) {
                    client.execute(SendMessage.builder()
                            .chatId(update.getMessage().getChatId())
                            .text("Contact received")
                            .replyMarkup(InlineKeyboardMarkup.builder()
                                    .keyboardRow(new InlineKeyboardRow(InlineKeyboardButton.builder()
                                            .text("I am OK").callbackData("checkin:ok").build()))
                                    .build())
                            .build());
                }
            } catch (TelegramApiException | RuntimeException e) {
                errors.add(e);
            }
            received.countDown();
        }
    }

    @Autowired
    RecordingBot bot;

    @Test
    void starterPollsDeserializesAndReplies() throws Exception {
        assertThat(bot.received.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(bot.errors).isEmpty();

        Update contact = bot.updates.get(0);
        assertThat(contact.getMessage().getContact().getUserId())
                .isEqualTo(contact.getMessage().getFrom().getId());
        assertThat(contact.getMessage().getContact().getPhoneNumber()).isEqualTo("+70000000001");

        Update callback = bot.updates.get(1);
        assertThat(callback.getCallbackQuery().getData()).isEqualTo("checkin:ok");
        assertThat(callback.getCallbackQuery().getMessage().getChatId()).isEqualTo(111L);

        assertThat(API.calls).anySatisfy(call -> assertThat(call)
                .startsWith("sendmessage ")
                .contains("\"chat_id\":\"111\"")
                .contains("\"callback_data\":\"checkin:ok\""));
    }
}
