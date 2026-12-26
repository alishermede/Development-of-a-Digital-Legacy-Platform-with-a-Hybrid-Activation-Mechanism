package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The tables of the second half of the process: {@code confirmation}, {@code confirmation_share},
 * {@code released_capsule} and {@code rekey_baseline}. Business times. Also the requests for new shares after the
 * release: {@code share_report}, {@code share_request} and {@code share_notice} (real time), {@code share_answer} and
 * {@code share_answer_item}.
 */
@Repository
class ReleaseStore {

    /** One re-sealed share of a confirmation. */
    record Item(UUID capsuleId, int keyVersion, UUID recipientId, byte[] sealedShare) {
    }

    /** A released capsule: when it is AVAILABLE, whether its recipients' notices are done, and the next attempt. */
    record Released(UUID capsuleId, UUID ownerId, UUID activationId, Instant availableAt, boolean notified,
            @Nullable Instant nextNoticeAt) {
    }

    private final JdbcClient jdbc;

    ReleaseStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A person's confirmation of an episode, replacing an earlier one of the same person (counted at most once). */
    void confirm(UUID ownerId, UUID activationId, UUID personId, String issuedAt, byte[] signature, List<Item> items,
            boolean counted, Instant now) {
        jdbc.sql("delete from confirmation where owner_id = ? and activation_id = ? and person_id = ?")
                .params(ownerId, activationId, personId).update();
        jdbc.sql("""
                insert into confirmation (owner_id, activation_id, person_id, issued_at, signature, received_at,
                                          counted)
                values (?, ?, ?, ?, ?, ?, ?)""")
                .params(ownerId, activationId, personId, issuedAt, signature, utc(now), counted).update();
        for (int position = 0; position < items.size(); position++) {
            Item item = items.get(position);
            jdbc.sql("""
                    insert into confirmation_share (owner_id, activation_id, person_id, position, capsule_id,
                                                    key_version, recipient_id, sealed_share)
                    values (?, ?, ?, ?, ?, ?, ?, ?)""")
                    .params(ownerId, activationId, personId, position, item.capsuleId(), item.keyVersion(),
                            item.recipientId(), item.sealedShare())
                    .update();
        }
    }

    boolean withdraw(UUID ownerId, UUID activationId, UUID personId) {
        return jdbc.sql("delete from confirmation where owner_id = ? and activation_id = ? and person_id = ?")
                .params(ownerId, activationId, personId).update() > 0;
    }

    boolean confirmed(UUID ownerId, UUID activationId, UUID personId) {
        return jdbc.sql("""
                select exists (select 1 from confirmation where owner_id = ? and activation_id = ? and person_id = ?)""")
                .params(ownerId, activationId, personId).query(Boolean.class).single();
    }

    /** Whether anybody confirmed this episode, counted or not. */
    boolean anyConfirmation(UUID ownerId, UUID activationId) {
        return jdbc.sql("select exists (select 1 from confirmation where owner_id = ? and activation_id = ?)")
                .params(ownerId, activationId).query(Boolean.class).single();
    }

    /** The confirmations that count towards the start of the waiting period. */
    int count(UUID ownerId, UUID activationId) {
        return jdbc.sql("select count(*) from confirmation where owner_id = ? and activation_id = ? and counted")
                .params(ownerId, activationId).query(Integer.class).single();
    }

    /** Deletes the confirmations of an episode with their shares (FR-ACT-10). */
    void deleteConfirmations(UUID ownerId, UUID activationId) {
        jdbc.sql("delete from confirmation where owner_id = ? and activation_id = ?").params(ownerId, activationId)
                .update();
    }

    /**
     * The shares sealed to this recipient for this capsule and key version, by trusted person: the last share sent
     * after a report takes the place of the one in the person's confirmation.
     */
    Map<UUID, byte[]> sharesFor(UUID ownerId, UUID activationId, UUID capsuleId, int keyVersion, UUID recipientId) {
        Map<UUID, byte[]> shares = new TreeMap<>();
        RowCallbackHandler put = rs -> shares.put(rs.getObject("person_id", UUID.class), rs.getBytes("sealed_share"));
        jdbc.sql("""
                select person_id, sealed_share from confirmation_share
                 where owner_id = ? and activation_id = ? and capsule_id = ? and key_version = ? and recipient_id = ?""")
                .params(ownerId, activationId, capsuleId, keyVersion, recipientId).query(put);
        jdbc.sql("""
                select a.person_id, i.sealed_share
                  from share_answer a join share_answer_item i on i.answer_id = a.id
                 where a.owner_id = ? and a.activation_id = ? and i.capsule_id = ? and i.key_version = ?
                   and i.recipient_id = ?
                 order by a.id""")
                .params(ownerId, activationId, capsuleId, keyVersion, recipientId).query(put);
        return shares;
    }

    // New shares after the release (FR-CRY-15)

    /** A recipient's capsule for which a trusted person was asked for a new share. */
    record ShareRequest(UUID capsuleId, UUID recipientId) {
    }

    /** The reports of this recipient and capsule after {@code since} that asked somebody, oldest first. */
    List<Instant> shareReports(UUID capsuleId, UUID recipientId, Instant since) {
        return jdbc.sql("""
                select reported_at from share_report
                 where capsule_id = ? and recipient_id = ? and reported_at > ? order by id""")
                .params(capsuleId, recipientId, utc(since))
                .query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).list();
    }

    void reportShares(UUID capsuleId, UUID recipientId, Instant now) {
        jdbc.sql("insert into share_report (capsule_id, recipient_id, reported_at) values (?, ?, ?)")
                .params(capsuleId, recipientId, utc(now)).update();
    }

    /** Opens the request, again if it was answered; the earlier answer counts until a new one comes. */
    void requestShare(UUID capsuleId, UUID recipientId, UUID personId, Instant now) {
        jdbc.sql("""
                insert into share_request (capsule_id, recipient_id, person_id, requested_at) values (?, ?, ?, ?)
                on conflict (capsule_id, recipient_id, person_id)
                do update set open = true, requested_at = excluded.requested_at""")
                .params(capsuleId, recipientId, personId, utc(now)).update();
    }

    /** The persons asked for this recipient's capsule who have not answered. */
    Set<UUID> openRequestsFor(UUID capsuleId, UUID recipientId) {
        return jdbc.sql("select person_id from share_request where capsule_id = ? and recipient_id = ? and open")
                .params(capsuleId, recipientId).query(UUID.class).set();
    }

    /** What this person was asked for and has not answered. */
    Set<ShareRequest> openRequestsOf(UUID personId) {
        return jdbc.sql("select capsule_id, recipient_id from share_request where person_id = ? and open")
                .param(personId)
                .query((rs, row) -> new ShareRequest(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).set();
    }

    /** Stores the answer as it was signed and closes the requests it covers. */
    void answerShareRequests(UUID ownerId, UUID activationId, UUID personId, String issuedAt, byte[] signature,
            List<Item> items) {
        long answer = jdbc.sql("""
                insert into share_answer (owner_id, activation_id, person_id, issued_at, signature)
                values (?, ?, ?, ?, ?) returning id""")
                .params(ownerId, activationId, personId, issuedAt, signature).query(Long.class).single();
        for (int position = 0; position < items.size(); position++) {
            Item item = items.get(position);
            jdbc.sql("""
                    insert into share_answer_item (answer_id, position, capsule_id, key_version, recipient_id,
                                                   sealed_share)
                    values (?, ?, ?, ?, ?, ?)""")
                    .params(answer, position, item.capsuleId(), item.keyVersion(), item.recipientId(),
                            item.sealedShare())
                    .update();
            jdbc.sql("""
                    update share_request set open = false
                     where capsule_id = ? and recipient_id = ? and person_id = ?""")
                    .params(item.capsuleId(), item.recipientId(), personId).update();
        }
    }

    /** Somebody to tell about reports; without a person it is the owner. */
    record ShareNotice(UUID ownerId, @Nullable UUID personId) {
    }

    /**
     * The trusted persons and owners who were not told since the last report that concerns them, got no message within
     * the interval, and for whom no attempt failed within {@code retry}. After {@code limit} without success a report
     * is no longer announced.
     */
    List<ShareNotice> waitingNotices(Instant now, Duration interval, Duration retry, Duration limit) {
        return jdbc.sql("""
                select w.owner_id, w.person_id
                  from (select c.owner_id, r.person_id, max(r.requested_at) as asked_at
                          from share_request r join released_capsule c on c.capsule_id = r.capsule_id
                         where r.open group by c.owner_id, r.person_id
                        union all
                        select c.owner_id, null, max(p.reported_at)
                          from share_report p join released_capsule c on c.capsule_id = p.capsule_id
                         group by c.owner_id) w
                 where w.asked_at > :oldest
                   and not exists (select 1 from share_notice n
                                    where n.owner_id = w.owner_id and n.person_id is not distinct from w.person_id
                                      and (case when n.accepted then n.sent_at >= w.asked_at or n.sent_at > :since
                                                else n.sent_at > :failedSince end))
                 order by w.asked_at, w.owner_id, w.person_id""")
                .param("oldest", utc(now.minus(limit))).param("since", utc(now.minus(interval)))
                .param("failedSince", utc(now.minus(retry)))
                .query((rs, row) -> new ShareNotice(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list();
    }

    /**
     * Takes the right to send this message, unless one was sent within the interval or an attempt failed within
     * {@code retry}. It counts as told only after {@link #noticeAccepted}, so after a crash meanwhile it
     * goes again after {@code retry}.
     */
    boolean claimNotice(ShareNotice notice, Instant now, Duration interval, Duration retry) {
        return jdbc.sql("""
                insert into share_notice (owner_id, person_id, sent_at, accepted) values (?, ?, ?, false)
                on conflict (owner_id, person_id) do update set sent_at = excluded.sent_at, accepted = false
                 where share_notice.sent_at <= case when share_notice.accepted then ?::timestamptz
                                                    else ?::timestamptz end""")
                .params(notice.ownerId(), notice.personId(), utc(now), utc(now.minus(interval)),
                        utc(now.minus(retry)))
                .update() == 1;
    }

    /** A channel took the message whose right was taken last. */
    void noticeAccepted(ShareNotice notice) {
        jdbc.sql("update share_notice set accepted = true where owner_id = ? and person_id is not distinct from ?")
                .params(notice.ownerId(), notice.personId()).update();
    }

    /** Releases a capsule to the recipients who have enough of its shares to rebuild the key (review of #63). */
    void release(UUID capsuleId, UUID ownerId, UUID activationId, Instant availableAt, List<UUID> recipients) {
        jdbc.sql("""
                insert into released_capsule (capsule_id, owner_id, activation_id, available_at) values (?, ?, ?, ?)
                on conflict (capsule_id) do nothing""")
                .params(capsuleId, ownerId, activationId, utc(availableAt)).update();
        for (UUID recipient : recipients) {
            jdbc.sql("insert into released_recipient (capsule_id, person_id) values (?, ?) on conflict do nothing")
                    .params(capsuleId, recipient).update();
        }
    }

    /** A request to confirm that no channel has taken: when the person is asked again. */
    record UnansweredRequest(UUID activationId, UUID messageId, Instant againAt) {
    }

    void requestNotTaken(UUID ownerId, UUID activationId, UUID personId, UUID messageId, Instant againAt) {
        jdbc.sql("""
                insert into confirmation_request (person_id, owner_id, activation_id, message_id, again_at)
                values (?, ?, ?, ?, ?) on conflict (person_id) do update
                   set activation_id = excluded.activation_id, message_id = excluded.message_id,
                       again_at = excluded.again_at""")
                .params(personId, ownerId, activationId, messageId, utc(againAt)).update();
    }

    Optional<UnansweredRequest> requestNotTaken(UUID personId) {
        return jdbc.sql("select activation_id, message_id, again_at from confirmation_request where person_id = ?")
                .param(personId)
                .query((rs, row) -> new UnansweredRequest(rs.getObject("activation_id", UUID.class),
                        rs.getObject("message_id", UUID.class),
                        rs.getObject("again_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /** This person is not asked again. */
    void requestDone(UUID personId) {
        jdbc.sql("delete from confirmation_request where person_id = ?").param(personId).update();
    }

    /** Nobody of this owner is asked again: the process does not wait for confirmations any more. */
    void requestsDone(UUID ownerId) {
        jdbc.sql("delete from confirmation_request where owner_id = ?").param(ownerId).update();
    }

    /** Whether the capsule was released to this recipient. */
    boolean releasedTo(UUID capsuleId, UUID personId) {
        return jdbc.sql("select exists (select 1 from released_recipient where capsule_id = ? and person_id = ?)")
                .params(capsuleId, personId).query(Boolean.class).single();
    }

    /** The recipients of a released capsule who were not told yet. */
    List<UUID> notToldYet(UUID capsuleId) {
        return jdbc.sql("""
                select person_id from released_recipient where capsule_id = ? and notified_at is null
                 order by person_id""")
                .param(capsuleId).query(UUID.class).list();
    }

    void told(UUID capsuleId, UUID personId, Instant now) {
        jdbc.sql("update released_recipient set notified_at = ? where capsule_id = ? and person_id = ?")
                .params(utc(now), capsuleId, personId).update();
    }

    void nextNotice(UUID capsuleId, Instant at) {
        jdbc.sql("update released_capsule set next_notice_at = ? where capsule_id = ?").params(utc(at), capsuleId)
                .update();
    }

    Optional<Released> released(UUID capsuleId) {
        return jdbc.sql("""
                select capsule_id, owner_id, activation_id, available_at, notified, next_notice_at
                  from released_capsule where capsule_id = ?""")
                .param(capsuleId)
                .query((rs, row) -> {
                    OffsetDateTime next = rs.getObject("next_notice_at", OffsetDateTime.class);
                    return new Released(rs.getObject("capsule_id", UUID.class), rs.getObject("owner_id", UUID.class),
                            rs.getObject("activation_id", UUID.class),
                            rs.getObject("available_at", OffsetDateTime.class).toInstant(), rs.getBoolean("notified"),
                            next == null ? null : next.toInstant());
                })
                .optional();
    }

    void markNotified(UUID capsuleId) {
        jdbc.sql("update released_capsule set notified = true where capsule_id = ?").param(capsuleId).update();
    }

    /** The current key versions of the owner's capsules at a cancellation (FR-CRY-18). */
    void saveRekeyBaseline(UUID ownerId) {
        jdbc.sql("""
                insert into rekey_baseline (owner_id, capsule_id, key_version)
                select owner_id, id, key_version from capsule where owner_id = ? and key_version > 0
                on conflict (owner_id, capsule_id) do update set key_version = excluded.key_version""")
                .param(ownerId).update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
