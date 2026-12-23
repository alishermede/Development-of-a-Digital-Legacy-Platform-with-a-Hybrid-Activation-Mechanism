package kz.dlp.activation;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The table {@code activation_settings}: one row per owner who saved settings or committed shares. */
@Repository
class ActivationSettingsStore {

    /** Saved settings, as in the contract's ActivationSettings. */
    record Settings(int checkInIntervalDays, String checkInTime, String timeZone, boolean sms, boolean telegram, int k,
            int waitingPeriodDays) {
    }

    private final JdbcClient jdbc;

    ActivationSettingsStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Settings> find(UUID ownerId) {
        return jdbc.sql("""
                select check_in_interval_days, check_in_time, time_zone, sms, telegram, k, waiting_period_days
                  from activation_settings where owner_id = ?""")
                .param(ownerId)
                .query((rs, row) -> new Settings(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getBoolean(4),
                        rs.getBoolean(5), rs.getInt(6), rs.getInt(7)))
                .optional();
    }

    void save(UUID ownerId, Settings settings, Instant now) {
        jdbc.sql("""
                insert into activation_settings (owner_id, check_in_interval_days, check_in_time, time_zone, sms,
                                                 telegram, k, waiting_period_days, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (owner_id) do update set
                    check_in_interval_days = excluded.check_in_interval_days, check_in_time = excluded.check_in_time,
                    time_zone = excluded.time_zone, sms = excluded.sms, telegram = excluded.telegram, k = excluded.k,
                    waiting_period_days = excluded.waiting_period_days, updated_at = excluded.updated_at""")
                .params(ownerId, settings.checkInIntervalDays(), settings.checkInTime(), settings.timeZone(),
                        settings.sms(), settings.telegram(), settings.k(), settings.waitingPeriodDays(),
                        OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .update();
    }
}
