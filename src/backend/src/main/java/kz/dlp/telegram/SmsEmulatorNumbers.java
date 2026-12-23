package kz.dlp.telegram;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The table {@code sms_emulator_number}: which Telegram user gets the emulated SMS of a number. */
@Repository
class SmsEmulatorNumbers {

    private final JdbcClient jdbc;

    SmsEmulatorNumbers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The user's own number; it replaces the user's earlier number, and an earlier user of this number. */
    @Transactional
    void subscribe(String phone, long telegramUserId, Instant now) {
        jdbc.sql("delete from sms_emulator_number where telegram_user_id = ? or phone = ?")
                .params(telegramUserId, phone).update();
        jdbc.sql("insert into sms_emulator_number (phone, telegram_user_id, subscribed_at) values (?, ?, ?)")
                .params(phone, telegramUserId, OffsetDateTime.ofInstant(now, ZoneOffset.UTC)).update();
    }

    boolean unsubscribe(long telegramUserId) {
        return jdbc.sql("delete from sms_emulator_number where telegram_user_id = ?").param(telegramUserId)
                .update() > 0;
    }

    Optional<Long> userOf(String phone) {
        return jdbc.sql("select telegram_user_id from sms_emulator_number where phone = ?").param(phone)
                .query(Long.class).optional();
    }
}
