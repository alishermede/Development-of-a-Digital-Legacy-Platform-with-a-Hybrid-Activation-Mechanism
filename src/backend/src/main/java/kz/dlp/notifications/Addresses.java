package kz.dlp.notifications;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Where a message goes now. The address is read before every attempt and never stored with the message, so a channel
 * that was removed or changed meanwhile is respected. Reads the tables of the auth, activation and trust modules
 * directly: they depend on this module.
 */
@Repository
class Addresses {

    private final JdbcClient jdbc;

    Addresses(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The address, or null when the receiver has none on this channel. */
    @Nullable String of(Message message, Channel channel) {
        if (message.personId() != null) {
            return switch (channel) {
                case EMAIL -> null;
                case TELEGRAM -> find("""
                        select c.telegram_user_id::text from person p join contact c on c.id = p.contact_id
                         where p.id = ? and p.invitation = 'ACCEPTED'""", message.personId());
                case SMS -> find("select phone from person where id = ? and invitation <> 'DECLINED'",
                        message.personId());
            };
        }
        if (message.contactId() != null) {
            return switch (channel) {
                case EMAIL -> null;
                case TELEGRAM -> find("select telegram_user_id::text from contact where id = ?", message.contactId());
                case SMS -> find("select min(phone) from person where contact_id = ? and invitation = 'ACCEPTED'",
                        message.contactId());
            };
        }
        return switch (channel) {
            case EMAIL -> find("select email from owner where id = ?", message.ownerId());
            case TELEGRAM -> find("select telegram_user_id::text from owner_telegram where owner_id = ?",
                    message.ownerId());
            case SMS -> find("select phone from owner_phone where owner_id = ?", message.ownerId());
        };
    }

    private @Nullable String find(String sql, @Nullable Object id) {
        return jdbc.sql(sql).param(id).query((rs, row) -> Optional.ofNullable(rs.getString(1))).optional()
                .flatMap(found -> found).orElse(null);
    }
}
