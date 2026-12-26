package kz.dlp.activation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.MessageQueue;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tells the owner on every channel that a trusted person confirmed or withdrew (FR-NOT-05; contract, "Activation"), so
 * that a living owner can cancel in time. What is due is the difference between table {@code confirmation} and what
 * the owner was told last ({@code confirmation_notice}), so the message always has the state of now. A message counts as
 * told only after a channel took it ({@link #taken}). The retries of {@link Outbox} say the same thing, so they stop
 * when the state changes. When no channel took it in the end, or the queue was full, the periodic job calls
 * {@link #sendWaiting}. After a crash the owner may get the same message once more.
 *
 * <p>Only in AWAITING_CONFIRMATION. The confirmation that starts the waiting period is told by the notice of the
 * waiting period ({@link Release#notice}), and after a cancellation or the release there is nothing to stop.
 */
@Component
public class ConfirmationNotices {

    /** The next message about the same person, or the next attempt when no channel took the last one. */
    static final Duration INTERVAL = Duration.ofHours(1);
    /** After so many messages that a channel took in one activation the next ones are {@link #LATER_INTERVAL} apart. */
    static final int FREQUENT_MESSAGES = 5;
    static final Duration LATER_INTERVAL = Duration.ofHours(24);

    /** A message to send: about this person's confirmation in this activation. */
    record Due(UUID ownerId, UUID personId, UUID activationId, String state) {
    }

    // The state of now of every person who confirmed or of whom the owner was told in this activation.
    private static final String DUE = """
            select s.owner_id, s.person_id, s.activation_id, s.state
              from (select p.owner_id, p.activation_id, coalesce(c.person_id, n.person_id) as person_id,
                           case when c.person_id is null then 'WITHDRAWN' when c.counted then 'CONFIRMED'
                                else 'NOT_COUNTED' end as state,
                           n.told, n.sent_at, n.accepted, n.messages
                      from activation_process p
                      cross join lateral (
                           select person_id from confirmation
                            where owner_id = p.owner_id and activation_id = p.activation_id
                            union
                           select person_id from confirmation_notice
                            where owner_id = p.owner_id and activation_id = p.activation_id) who
                      left join confirmation c on c.owner_id = p.owner_id and c.activation_id = p.activation_id
                                              and c.person_id = who.person_id
                      left join confirmation_notice n on n.owner_id = p.owner_id and n.activation_id = p.activation_id
                                                     and n.person_id = who.person_id
                     where p.state = 'AWAITING_CONFIRMATION') s
             where (s.told is null or ((s.told <> s.state or not s.accepted)
                   and s.sent_at <= case when s.accepted and s.messages >= :frequent
                                         then :laterSince::timestamptz else :since::timestamptz end))
            """;

    private final JdbcClient jdbc;
    private final ActivationStore store;
    private final ReleaseStore releases;
    private final Readiness readiness;
    private final Release release;
    private final TrustNetwork trust;
    private final MessageQueue messages;
    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private final OwnerLock ownerLock;
    private final SecurityClock security;

    ConfirmationNotices(JdbcClient jdbc, ActivationStore store, ReleaseStore releases, Readiness readiness,
            Release release, TrustNetwork trust, MessageQueue messages, Outbox outbox,
            TransactionTemplate transaction, OwnerLock ownerLock, SecurityClock security) {
        this.jdbc = jdbc;
        this.store = store;
        this.releases = releases;
        this.readiness = readiness;
        this.release = release;
        this.trust = trust;
        this.messages = messages;
        this.outbox = outbox;
        this.transaction = transaction;
        this.ownerLock = ownerLock;
        this.security = security;
    }

    /** A person confirmed or withdrew in the current transaction: the owner is told after the commit. */
    void changed(UUID ownerId, UUID personId) {
        messages.sendAfterCommit(() -> send(ownerId, personId));
    }

    /**
     * Queues the messages that are still to be sent; the periodic job runs it. While the queue works on earlier
     * messages the run is skipped, as in {@link InvalidShares#sendWaiting}.
     */
    public void sendWaiting() {
        waiting().run();
    }

    /** Reads what is still to be sent; the result queues it. */
    Runnable waiting() {
        List<Due> found = messages.pending() > 0 ? List.of() : due(security.now(), null, null);
        return () -> found.forEach(due -> changed(due.ownerId(), due.personId()));
    }

    // The message is stored in a short transaction and goes after it, with no lock and no connection.
    private void send(UUID ownerId, UUID personId) {
        UUID message = transaction.execute(status -> take(ownerId, personId));
        if (message != null) {
            outbox.send(message);
        }
    }

    /**
     * Whether a message still says what is true: the owner can still cancel this activation, and the person did not
     * confirm or withdraw since. Without a lock, asked before each channel.
     */
    boolean wanted(Message message) {
        return jdbc.sql("""
                select exists (select 1 from activation_process p
                                 left join confirmation c on c.owner_id = p.owner_id
                                       and c.activation_id = p.activation_id and c.person_id = ?
                                where p.owner_id = ? and p.activation_id = ? and p.state = 'AWAITING_CONFIRMATION'
                                  and ? = case when c.person_id is null then 'WITHDRAWN' when c.counted then 'CONFIRMED'
                                               else 'NOT_COUNTED' end)""")
                .params(message.subjectId(), message.ownerId(), message.activationId(), message.version())
                .query(Boolean.class).single();
    }

    /** A channel took the message; a second channel of the same message changes nothing. */
    void taken(Message message) {
        jdbc.sql("""
                update confirmation_notice set accepted = true, messages = messages + 1
                 where owner_id = ? and person_id = ? and activation_id = ? and told = ? and not accepted""")
                .params(message.ownerId(), message.subjectId(), message.activationId(), message.version()).update();
    }

    // Read again under the owner lock: the owner may have cancelled, or the waiting period may have started. The
    // time of the attempt is stored first, so nobody else sends the same message meanwhile.
    private @Nullable UUID take(UUID ownerId, UUID personId) {
        ownerLock.lockAll(List.of(ownerId));
        Instant now = security.now();
        List<Due> found = due(now, ownerId, personId);
        if (found.isEmpty()) {
            return null;
        }
        Due due = found.getFirst();
        jdbc.sql("""
                insert into confirmation_notice (owner_id, person_id, activation_id, told, sent_at, accepted, messages)
                values (?, ?, ?, ?, ?, false, 0)
                on conflict (owner_id, person_id) do update
                   set told = excluded.told, sent_at = excluded.sent_at, accepted = false,
                       messages = case when confirmation_notice.activation_id = excluded.activation_id
                                       then confirmation_notice.messages else 0 end,
                       activation_id = excluded.activation_id""")
                .params(ownerId, personId, due.activationId(), due.state(), utc(now)).update();
        Message message = Message.toOwner(ProcessDeliveries.CONFIRMATION_CHANGED, ownerId)
                .about(due.activationId(), due.state(), personId);
        outbox.store(message, release.ownerContents(ownerId, ConfirmationTexts.of(store.owner(ownerId).language())
                .message(due.state(), store.find(ownerId).reported(), trust.name(ownerId, personId),
                        releases.count(ownerId, due.activationId()),
                        readiness.confirmationsNeeded(ownerId), release.cabinet())));
        return message.id();
    }

    private List<Due> due(Instant now, @Nullable UUID ownerId, @Nullable UUID personId) {
        return jdbc.sql(DUE + """
                   and (:owner::uuid is null or (s.owner_id = :owner::uuid and s.person_id = :person::uuid))
                 order by s.owner_id, s.person_id""")
                .param("frequent", FREQUENT_MESSAGES).param("since", utc(now.minus(INTERVAL)))
                .param("laterSince", utc(now.minus(LATER_INTERVAL)))
                .param("owner", ownerId).param("person", personId)
                .query(ConfirmationNotices::row).list();
    }

    private static Due row(ResultSet rs, int row) throws SQLException {
        return new Due(rs.getObject("owner_id", UUID.class), rs.getObject("person_id", UUID.class),
                rs.getObject("activation_id", UUID.class), rs.getString("state"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
