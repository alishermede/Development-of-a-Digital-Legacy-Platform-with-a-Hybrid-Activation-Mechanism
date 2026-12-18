package kz.dlp.telegramcompat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

class ClientRateLimitTest {

    @Test
    void http429ExposesRetryAfter() {
        FakeBotApi api = new FakeBotApi();
        OkHttpTelegramClient client = new OkHttpTelegramClient("123:fake", api.url());

        TelegramApiRequestException e = catchThrowableOfType(TelegramApiRequestException.class,
                () -> client.execute(SendMessage.builder().chatId("429").text("x").build()));

        assertThat(e.getErrorCode()).isEqualTo(429);
        assertThat(e.getParameters().getRetryAfter()).isEqualTo(3);
    }
}
