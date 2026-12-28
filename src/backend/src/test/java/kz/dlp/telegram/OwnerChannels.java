package kz.dlp.telegram;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Gives a test owner the channels that the cabinet sets up. */
final class OwnerChannels {

    private OwnerChannels() {
    }

    static void link(JdbcClient jdbc, UUID ownerId) {
        jdbc.sql("insert into owner_telegram (owner_id, telegram_user_id, linked_at) values (?, ?, now())")
                .params(ownerId, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)).update();
    }

    static long telegramOf(JdbcClient jdbc, UUID ownerId) {
        return jdbc.sql("select telegram_user_id from owner_telegram where owner_id = ?").param(ownerId)
                .query(Long.class).single();
    }

    /** A verified number that the SMS emulator knows; returns the Telegram user who gets its messages. */
    static long phone(JdbcClient jdbc, UUID ownerId) {
        String number = "+7708" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        jdbc.sql("insert into owner_phone (owner_id, phone, verified_at) values (?, ?, now())")
                .params(ownerId, number).update();
        return subscribe(jdbc, number);
    }

    /** The Telegram user who gets the SMS of this number from now on. */
    static long subscribe(JdbcClient jdbc, String number) {
        long emulator = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        jdbc.sql("insert into sms_emulator_number (phone, telegram_user_id, subscribed_at) values (?, ?, now())")
                .params(number, emulator).update();
        return emulator;
    }

    static List<String> texts(TelegramTestConfiguration.RecordingSmsTransport sms, long telegramUserId) {
        return sms.sent.stream().filter(message -> message.getChatId().equals(Long.toString(telegramUserId)))
                .map(message -> message.getText()).toList();
    }
}
