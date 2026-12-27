package kz.dlp.trust;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The tables {@code person}, {@code contact}, {@code invitation_send}, {@code lost_key} and {@code key_change}. The
 * owner's name, address and language are read from {@code owner} of the auth module: invited persons see the name,
 * and notices about a person go to the owner's address.
 */
@Repository
class PersonRepository {

    /**
     * One person of an owner, with the current key of their contact. The key is known to the owner only after the
     * person accepted: before that the same Telegram user may have a key for another owner, which this owner must
     * not see (contract, "Invitations").
     */
    record PersonRow(UUID id, UUID ownerId, @Nullable String name, @Nullable String phone, boolean trustedPerson,
            boolean recipient, String invitation, Instant invitationExpiresAt, byte @Nullable [] currentKey,
            boolean keyLost, byte @Nullable [] verifiedKey) {

        /** Key status of the contract (FR-CRY-17): VERIFIED only while the verified key is the current key. */
        String keyStatus() {
            if (currentKey == null) {
                return "NONE";
            }
            if (keyLost) {
                return "LOST";
            }
            return verifiedKey != null && Arrays.equals(verifiedKey, currentKey) ? "VERIFIED" : "UNVERIFIED";
        }

        /**
         * The person declined, or their name was deleted (FR-INV-08): the entry stays in the owner's list until the
         * owner deletes it, but this person can no longer be a recipient and takes no place in the limits.
         */
        boolean gone() {
            return "DECLINED".equals(invitation) || name == null;
        }

        /** Invitation status of the contract; EXPIRED is not stored. */
        String invitationStatus(Instant now) {
            return "SENT".equals(invitation) && !invitationExpiresAt.isAfter(now) ? "EXPIRED" : invitation;
        }
    }

    private static final String SELECT = """
            select p.id, p.owner_id, p.name, p.phone, p.trusted_person, p.recipient, p.invitation,
                   p.invitation_expires_at,
                   case when p.invitation = 'ACCEPTED' then c.public_key end as public_key,
                   coalesce(c.key_lost, false) as key_lost,
                   p.verified_public_key
              from person p left join contact c on c.id = p.contact_id
            """;

    private final JdbcClient jdbc;

    PersonRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<PersonRow> findByOwner(UUID ownerId) {
        return jdbc.sql(SELECT + " where p.owner_id = ? order by p.created_at, p.id").param(ownerId)
                .query(PersonRepository::row).list();
    }

    Optional<PersonRow> find(UUID ownerId, UUID personId) {
        return jdbc.sql(SELECT + " where p.owner_id = ? and p.id = ?").params(ownerId, personId)
                .query(PersonRepository::row).optional();
    }

    boolean phoneTaken(UUID ownerId, String phone) {
        return jdbc.sql("select exists (select 1 from person where owner_id = ? and phone = ?)")
                .params(ownerId, phone).query(Boolean.class).single();
    }

    void insert(UUID id, UUID ownerId, String name, String phone, boolean trustedPerson, boolean recipient,
            byte[] tokenHash, Instant expiresAt, Instant now) {
        jdbc.sql("""
                insert into person (id, owner_id, name, phone, trusted_person, recipient, invitation,
                                    invitation_token_hash, invitation_expires_at, created_at)
                values (?, ?, ?, ?, ?, ?, 'SENT', ?, ?, ?)""")
                .params(id, ownerId, name, phone, trustedPerson, recipient, tokenHash, utc(expiresAt), utc(now))
                .update();
    }

    void update(UUID personId, @Nullable String name, boolean trustedPerson, boolean recipient) {
        jdbc.sql("update person set name = ?, trusted_person = ?, recipient = ? where id = ?")
                .params(name, trustedPerson, recipient, personId).update();
    }

    /** Deletes the entry, and the contact as {@link #erase} does. The caller holds the owner lock. */
    void delete(UUID personId) {
        UUID contactId = contactOf(personId);
        jdbc.sql("delete from person where id = ?").param(personId).update();
        deleteUnusedContact(contactId);
    }

    /** A new invitation link: the old token stops working. */
    void replaceInvitation(UUID personId, byte[] tokenHash, Instant expiresAt) {
        jdbc.sql("update person set invitation_token_hash = ?, invitation_expires_at = ? where id = ?")
                .params(tokenHash, utc(expiresAt), personId).update();
    }

    void markVerified(UUID personId, byte[] publicKey) {
        jdbc.sql("update person set verified_public_key = ? where id = ?").params(publicKey, personId).update();
    }

    /**
     * Whether a capsule lists the person as a recipient. Reads the capsules module's table directly: capsules
     * depends on trust, so trust cannot call it.
     */
    boolean isRecipientOfACapsule(UUID personId) {
        return jdbc.sql("select exists (select 1 from capsule_recipient where person_id = ?)")
                .param(personId).query(Boolean.class).single();
    }

    /**
     * Invitations of the owner in the 24 hours before {@code now}, oldest first; older rows are deleted on the way.
     */
    List<Instant> invitationsSince(UUID ownerId, Instant since) {
        jdbc.sql("delete from invitation_send where owner_id = ? and sent_at <= ?").params(ownerId, utc(since))
                .update();
        return jdbc.sql("select sent_at from invitation_send where owner_id = ? order by sent_at")
                .param(ownerId).query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).list();
    }

    void recordInvitation(UUID ownerId, Instant now) {
        jdbc.sql("insert into invitation_send (owner_id, sent_at) values (?, ?)").params(ownerId, utc(now)).update();
    }

    /**
     * The k the owner saved in {@code activation_settings} of the activation module, or null before the first save.
     * Read directly: the activation module depends on trust, so trust cannot call it.
     */
    @Nullable Integer savedK(UUID ownerId) {
        return jdbc.sql("select k from activation_settings where owner_id = ?").param(ownerId).query(Integer.class)
                .optional().orElse(null);
    }

    /** An accepted person with their Telegram account, for messages of the activation. */
    record AcceptedContact(PersonRow person, long telegramUserId, @Nullable String language) {
    }

    private static final String ACCEPTED_CONTACTS = SELECT.replace("from person p left join contact c",
            ", c.telegram_user_id, c.language from person p join contact c")
            + " where p.invitation = 'ACCEPTED'";

    List<AcceptedContact> acceptedContacts(UUID ownerId) {
        return jdbc.sql(ACCEPTED_CONTACTS + " and p.owner_id = ? order by p.created_at, p.id").param(ownerId)
                .query((rs, row) -> new AcceptedContact(row(rs, row), rs.getLong("telegram_user_id"),
                        rs.getString("language")))
                .list();
    }

    List<AcceptedContact> acceptedContactsOf(long telegramUserId) {
        return jdbc.sql(ACCEPTED_CONTACTS + " and c.telegram_user_id = ? order by p.created_at, p.id")
                .param(telegramUserId)
                .query((rs, row) -> new AcceptedContact(row(rs, row), rs.getLong("telegram_user_id"),
                        rs.getString("language")))
                .list();
    }

    /** The owner's language, for the invitation SMS: the invited person's language is not known yet. */
    String ownerLanguage(UUID ownerId) {
        return jdbc.sql("select language from owner where id = ?").param(ownerId).query(String.class).single();
    }

    /** The owner's name for invited persons, or null before the owner sets it (FR-INV-04). */
    @Nullable String ownerName(UUID ownerId) {
        return jdbc.sql("select name from owner where id = ?").param(ownerId).query(String.class).optional()
                .orElse(null);
    }

    /** An invitation found by the token of its link, with the Telegram user it is bound to, if any. */
    record InvitationRow(UUID personId, UUID ownerId, @Nullable String ownerName, boolean trustedPerson,
            boolean recipient, @Nullable String phone, String invitation, Instant expiresAt,
            @Nullable Long boundTelegramUserId) {

        /** Usable by this Telegram user: sent, not expired, and bound to nobody or to them. */
        boolean usableBy(long telegramUserId, Instant now) {
            return "SENT".equals(invitation) && expiresAt.isAfter(now)
                    && (boundTelegramUserId == null || boundTelegramUserId == telegramUserId);
        }
    }

    Optional<InvitationRow> findInvitation(byte[] tokenHash) {
        return jdbc.sql("""
                select p.id, p.owner_id, o.name as owner_name, p.trusted_person, p.recipient, p.phone, p.invitation,
                       p.invitation_expires_at, c.telegram_user_id
                  from person p join owner o on o.id = p.owner_id left join contact c on c.id = p.contact_id
                 where p.invitation_token_hash = ?""")
                .param(tokenHash)
                .query((rs, row) -> new InvitationRow(rs.getObject("id", UUID.class),
                        rs.getObject("owner_id", UUID.class), rs.getString("owner_name"),
                        rs.getBoolean("trusted_person"), rs.getBoolean("recipient"), rs.getString("phone"),
                        rs.getString("invitation"),
                        rs.getObject("invitation_expires_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("telegram_user_id", Long.class)))
                .optional();
    }

    /** The contact of a Telegram user. */
    record ContactRow(UUID id, byte @Nullable [] publicKey, boolean keyLost, @Nullable String language) {
    }

    Optional<ContactRow> findContact(long telegramUserId) {
        return jdbc.sql("select id, public_key, key_lost, language from contact where telegram_user_id = ?")
                .param(telegramUserId)
                .query((rs, row) -> new ContactRow(rs.getObject("id", UUID.class), rs.getBytes("public_key"),
                        rs.getBoolean("key_lost"), rs.getString("language")))
                .optional();
    }

    /**
     * The contact of a Telegram user, locked until the transaction ends: invitations of different owners share it,
     * so the first key is registered by one acceptance at a time (review of #56). Take it after the owner lock.
     */
    Optional<ContactRow> lockContactOf(long telegramUserId) {
        return jdbc.sql("select id, public_key, key_lost, language from contact where telegram_user_id = ? for update")
                .param(telegramUserId)
                .query((rs, row) -> new ContactRow(rs.getObject("id", UUID.class), rs.getBytes("public_key"),
                        rs.getBoolean("key_lost"), rs.getString("language")))
                .optional();
    }

    /**
     * The contact of a Telegram user, created on first use and locked until the transaction ends, so that the
     * deletion of an unused contact ({@link #erase}) does not take it away before a person is bound to it.
     */
    ContactRow contact(long telegramUserId, Instant now) {
        jdbc.sql("""
                insert into contact (id, telegram_user_id, created_at) values (?, ?, ?)
                on conflict (telegram_user_id) do update set telegram_user_id = excluded.telegram_user_id""")
                .params(UUID.randomUUID(), telegramUserId, utc(now)).update();
        return findContact(telegramUserId).orElseThrow();
    }

    /** Whether another person of the owner is already bound to this contact. */
    boolean contactTakenByAnother(UUID ownerId, UUID contactId, UUID personId) {
        return jdbc.sql("select exists (select 1 from person where owner_id = ? and contact_id = ? and id <> ?)")
                .params(ownerId, contactId, personId).query(Boolean.class).single();
    }

    void bindContact(UUID personId, UUID contactId) {
        jdbc.sql("update person set contact_id = ? where id = ?").params(contactId, personId).update();
    }

    /** Registers the contact's key if it has none yet; the language changes only when one is given. */
    void registerKey(UUID contactId, byte[] publicKey, @Nullable String language, Instant now) {
        jdbc.sql("""
                update contact set key_registered_at = case when public_key is null then ? else key_registered_at end,
                                   public_key = coalesce(public_key, ?), language = coalesce(?, language)
                 where id = ?""").params(utc(now), publicKey, language, contactId).update();
    }

    /** Acceptance uses up the token. */
    void accept(UUID personId, Instant now) {
        jdbc.sql("""
                update person set invitation = 'ACCEPTED', invitation_token_hash = null, accepted_at = ?
                 where id = ?""").params(utc(now), personId).update();
    }

    /** A decline, of the invitation or later of the role. */
    void decline(UUID personId) {
        erase(personId, "DECLINED");
    }

    /** The invitation expired without an answer: the status stays SENT and shows as EXPIRED. */
    void expire(UUID personId) {
        erase(personId, "SENT");
    }

    /**
     * Deletes everything that identifies the person (FR-INV-08): the name and phone the owner typed, the link's token,
     * the Telegram user and the verified key. The caller holds the owner lock.
     */
    private void erase(UUID personId, String invitation) {
        UUID contactId = contactOf(personId);
        jdbc.sql("""
                update person set invitation = ?, name = null, phone = null, invitation_token_hash = null,
                                  contact_id = null, verified_public_key = null
                 where id = ?""").params(invitation, personId).update();
        deleteUnusedContact(contactId);
    }

    private @Nullable UUID contactOf(UUID personId) {
        return jdbc.sql("select contact_id from person where id = ?").param(personId)
                .query((rs, row) -> Optional.ofNullable(rs.getObject(1, UUID.class))).single().orElse(null);
    }

    /**
     * Deletes the contact of a person who left it when no other owner's person uses it, except one with a lost key: a
     * key reported lost must never be accepted again (contract, "The person's key"). The contact is locked after the
     * owner, as everywhere.
     */
    private void deleteUnusedContact(@Nullable UUID contactId) {
        if (contactId == null) {
            return;
        }
        jdbc.sql("select id from contact where id = ? for update").param(contactId).query(UUID.class).optional();
        // A statement of its own after the lock, so it sees a person bound to the contact meanwhile.
        jdbc.sql("""
                delete from contact c
                 where c.id = ? and not exists (select 1 from person p where p.contact_id = c.id)
                   and not exists (select 1 from lost_key l where l.contact_id = c.id)""")
                .param(contactId).update();
    }

    /** An invitation whose time is over. */
    record Expired(UUID personId, UUID ownerId) {
    }

    private static final String EXPIRED =
            " from person where invitation = 'SENT' and phone is not null and invitation_expires_at <= ?";

    List<Expired> expiredInvitations(Instant now) {
        return jdbc.sql("select id, owner_id" + EXPIRED + " order by invitation_expires_at, id").param(utc(now))
                .query((rs, row) -> new Expired(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class)))
                .list();
    }

    boolean isExpired(UUID personId, Instant now) {
        return jdbc.sql("select exists (select 1" + EXPIRED + " and id = ?)").params(utc(now), personId)
                .query(Boolean.class).single();
    }

    /** One owner whose invitation a Telegram user accepted. */
    record AcceptedRow(UUID ownerId, @Nullable String ownerName, boolean trustedPerson, boolean recipient,
            byte @Nullable [] verifiedKey) {
    }

    List<AcceptedRow> acceptedBy(UUID contactId) {
        return jdbc.sql("""
                select p.owner_id, o.name as owner_name, p.trusted_person, p.recipient, p.verified_public_key
                  from person p join owner o on o.id = p.owner_id
                 where p.contact_id = ? and p.invitation = 'ACCEPTED'
                 order by p.created_at, p.id""")
                .param(contactId)
                .query((rs, row) -> new AcceptedRow(rs.getObject("owner_id", UUID.class), rs.getString("owner_name"),
                        rs.getBoolean("trusted_person"), rs.getBoolean("recipient"),
                        rs.getBytes("verified_public_key")))
                .list();
    }

    /**
     * One link of a person to an owner, with what a notice to the owner needs: the name the owner typed, and the
     * owner's address, language, linked Telegram account and verified phone. The last two are read from
     * {@code owner_telegram} and {@code owner_phone} directly: the activation module depends on trust, so trust
     * cannot call it.
     */
    record Link(UUID personId, UUID ownerId, @Nullable String name, String ownerEmail, String ownerLanguage,
            @Nullable Long ownerTelegram, @Nullable String ownerPhone) {
    }

    private static final String NOTICE_LINKS = """
            select p.id, p.owner_id, p.name, o.email, o.language, t.telegram_user_id, f.phone
              from person p join owner o on o.id = p.owner_id left join owner_telegram t on t.owner_id = o.id
                   left join owner_phone f on f.owner_id = o.id
            """;
    private static final String LINKS = NOTICE_LINKS + " where p.contact_id = ? and p.invitation = 'ACCEPTED'";

    List<Link> links(UUID contactId) {
        return jdbc.sql(LINKS + " order by p.owner_id").param(contactId).query(PersonRepository::link).list();
    }

    /** The owners a missed key check concerns: the person had accepted them before the check was asked for. */
    List<Link> linksBeforeTheRequest(UUID contactId) {
        return jdbc.sql(LINKS + " and coalesce(p.accepted_at, p.created_at) <= "
                + "(select key_check_asked_at from contact where id = p.contact_id) order by p.owner_id")
                .param(contactId).query(PersonRepository::link).list();
    }

    /** The link of a person who may not have accepted, for the notice of a declined invitation. */
    Link linkOf(UUID personId) {
        return jdbc.sql(NOTICE_LINKS + " where p.id = ?").param(personId).query(PersonRepository::link).single();
    }

    Optional<Link> link(UUID contactId, UUID ownerId) {
        return jdbc.sql(LINKS + " and p.owner_id = ?").params(contactId, ownerId).query(PersonRepository::link)
                .optional();
    }

    /** The contact, locked until the transaction ends; empty if it was deleted with its last person. */
    Optional<ContactRow> lockContact(UUID contactId) {
        return jdbc.sql("select id, public_key, key_lost, language from contact where id = ? for update")
                .param(contactId)
                .query((rs, row) -> new ContactRow(rs.getObject("id", UUID.class), rs.getBytes("public_key"),
                        rs.getBoolean("key_lost"), rs.getString("language")))
                .optional();
    }

    void keyChecked(UUID contactId, Instant now) {
        jdbc.sql("update contact set key_checked_at = ? where id = ?").params(utc(now), contactId).update();
    }

    /** Every failed check is a reaction to the regular request, also one the owners are not told of. */
    void keyCheckFailed(UUID contactId, Instant now) {
        jdbc.sql("update contact set key_check_failed_at = ? where id = ?").params(utc(now), contactId).update();
    }

    /**
     * Takes the right to tell the owners that a key check failed, unless they were told after {@code since}. One
     * statement, so two failed checks at once notify once.
     */
    boolean claimCheckNotice(UUID contactId, Instant now, Instant since) {
        return jdbc.sql("""
                update contact set key_check_notified_at = ?
                 where id = ? and (key_check_notified_at is null or key_check_notified_at <= ?)""")
                .params(utc(now), contactId, utc(since)).update() == 1;
    }

    /** The steps of the regular key check (FR-CRY-10); at most one of them is due for a person. */
    enum KeyCheckStep {

        /** 180 days without a proof of the key and without a request. */
        ASK("key_check_asked_at", PROVEN + " <= :now - interval '180 days' "
                + "and (key_check_asked_at is null or key_check_asked_at <= :now - interval '180 days')"),
        /** No reaction for 7 days. */
        REMIND("key_check_reminded_at", NO_REACTION + " and key_check_asked_at <= :now - interval '7 days' "
                + "and (key_check_reminded_at is null or key_check_reminded_at < key_check_asked_at)"),
        /** No reaction for 7 days after the reminder. */
        TELL_OWNERS("key_check_missed_at", NO_REACTION + " and key_check_reminded_at >= key_check_asked_at "
                + "and key_check_reminded_at <= :now - interval '7 days' "
                + "and (key_check_missed_at is null or key_check_missed_at < key_check_asked_at)");

        private final String column;
        private final String due;

        KeyCheckStep(String column, String due) {
            this.column = column;
            this.due = "public_key is not null and not key_lost and " + due;
        }
    }

    /** The last time the key was known to be on the phone: the last successful check, or the registration. */
    private static final String PROVEN = "greatest(key_checked_at, key_registered_at, created_at)";
    /** Asked, and since then neither a successful check nor a failed one. */
    private static final String NO_REACTION = "key_check_asked_at > " + PROVEN
            + " and (key_check_failed_at is null or key_check_failed_at < key_check_asked_at)";

    /** A Telegram user with a current key; the phone is the one an owner invited, the person's own (FR-INV-05). */
    record KeyHolder(UUID contactId, long telegramUserId, @Nullable String language, @Nullable String phone) {
    }

    /** The people for whom this step is due: accepted by at least one owner, with a key that is not lost. */
    List<KeyHolder> keyChecksDue(KeyCheckStep step, Instant now) {
        return jdbc.sql("""
                select c.id, c.telegram_user_id, c.language, min(p.phone) as phone
                  from contact c join person p on p.contact_id = c.id and p.invitation = 'ACCEPTED'
                 where c.id in (select id from contact where %s)
                 group by c.id order by c.id""".formatted(step.due))
                .param("now", utc(now))
                .query((rs, row) -> new KeyHolder(rs.getObject("id", UUID.class), rs.getLong("telegram_user_id"),
                        rs.getString("language"), rs.getString("phone")))
                .list();
    }

    /** Takes the right to do this step; false when it was done, or the person reacted, in the meantime. */
    boolean claimKeyCheckStep(KeyCheckStep step, UUID contactId, Instant now) {
        return jdbc.sql("update contact set " + step.column + " = :now where id = :id and " + step.due)
                .param("now", utc(now)).param("id", contactId).update() == 1;
    }

    /** Whether the person still has not reacted to the regular request, so that a retry of it makes sense. */
    boolean keyCheckOpen(UUID contactId) {
        return jdbc.sql("select exists (select 1 from contact where id = ? and public_key is not null and not key_lost"
                + " and " + NO_REACTION + ")").param(contactId).query(Boolean.class).single();
    }

    /** Whether the invitation can still be used and nobody opened its link yet. */
    boolean invitationOpen(UUID personId, Instant now) {
        return jdbc.sql("""
                select exists (select 1 from person where id = ? and invitation = 'SENT' and contact_id is null
                                                      and invitation_expires_at > ?)""")
                .params(personId, utc(now)).query(Boolean.class).single();
    }

    boolean exists(UUID personId) {
        return jdbc.sql("select exists (select 1 from person where id = ?)").param(personId).query(Boolean.class)
                .single();
    }

    /** The key is lost: it stays for the record but is not current, and it is never accepted again. */
    void markLost(UUID contactId, byte[] publicKey, Instant now) {
        jdbc.sql("update contact set key_lost = true where id = ?").param(contactId).update();
        jdbc.sql("insert into lost_key (contact_id, public_key, lost_at) values (?, ?, ?) on conflict do nothing")
                .params(contactId, publicKey, utc(now)).update();
    }

    boolean wasLost(UUID contactId, byte[] publicKey) {
        return jdbc.sql("select exists (select 1 from lost_key where contact_id = ? and public_key = ?)")
                .params(contactId, publicKey).query(Boolean.class).single();
    }

    /**
     * A new key after a loss. The owners' verified keys stay the old ones, so every link is UNVERIFIED until the
     * owner compares the new safety code (FR-CRY-17).
     */
    void replaceKey(UUID contactId, byte[] publicKey, Instant now) {
        jdbc.sql("""
                update contact set public_key = ?, key_lost = false, key_registered_at = ?, key_checked_at = null,
                                   key_check_notified_at = null, key_check_failed_at = null
                 where id = ?""").params(publicKey, utc(now), contactId).update();
    }

    /** Loss reports and new keys after {@code since}, oldest first; older rows are deleted on the way. */
    List<Instant> keyChangesSince(UUID contactId, Instant since) {
        jdbc.sql("delete from key_change where contact_id = ? and changed_at <= ?").params(contactId, utc(since))
                .update();
        return jdbc.sql("select changed_at from key_change where contact_id = ? order by changed_at")
                .param(contactId).query((rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant()).list();
    }

    void recordKeyChange(UUID contactId, Instant now) {
        jdbc.sql("insert into key_change (contact_id, changed_at) values (?, ?)").params(contactId, utc(now)).update();
    }

    private static Link link(ResultSet rs, int row) throws SQLException {
        return new Link(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class), rs.getString("name"),
                rs.getString("email"), rs.getString("language"), rs.getObject("telegram_user_id", Long.class),
                rs.getString("phone"));
    }

    private static PersonRow row(ResultSet rs, int row) throws SQLException {
        return new PersonRow(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                rs.getString("name"), rs.getString("phone"), rs.getBoolean("trusted_person"),
                rs.getBoolean("recipient"), rs.getString("invitation"),
                rs.getObject("invitation_expires_at", OffsetDateTime.class).toInstant(), rs.getBytes("public_key"),
                rs.getBoolean("key_lost"), rs.getBytes("verified_public_key"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
