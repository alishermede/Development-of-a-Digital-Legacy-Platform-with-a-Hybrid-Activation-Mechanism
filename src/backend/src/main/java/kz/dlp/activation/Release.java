package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.dlp.capsules.CapsuleCatalog;
import kz.dlp.notifications.Content;
import kz.dlp.notifications.DeliveryListener;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.security.WebOrigins;
import kz.dlp.shares.ShareVault;
import kz.dlp.trust.TrustNetwork;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The waiting period and the release (contract, "Activation"; FR-ACT-09, FR-ACT-11, FR-ACT-15, FR-NOT-06, FR-NOT-14),
 * and what a recipient sees after it (FR-TRU-08, FR-TRU-09). Every method that changes the process runs inside the
 * transaction of its caller, under the owner lock.
 *
 * <p>The waiting period counts only while the owner is told: at its start and every 24 hours the owner gets a notice on
 * every channel (email, Telegram, SMS). When none of them confirms transport, the countdown pauses; the next confirmed
 * notice, also a retry of the same one ({@link #noticeTaken}), starts the full waiting period again (FR-NOT-14).
 * A notice or an end that comes late ({@link LateEvents}) is handled in the same way: while the server was down, the
 * owner was not told and could not cancel.
 */
@Service
public class Release {

    /** The waiting-period notice repeats this often (FR-ACT-09). */
    static final Duration NOTICE_INTERVAL = Duration.ofHours(24);
    /** A notice that no channel confirmed is tried again this soon. */
    static final Duration NOTICE_RETRY = Duration.ofHours(1);
    /**
     * Recipients' notices are tried for this long after the capsule became AVAILABLE; a recipient who was not reached
     * still finds the capsule when they open the Mini App (section 13.1).
     */
    static final Duration RECIPIENT_NOTICE_LIMIT = Duration.ofDays(7);

    static final String NOT_AVAILABLE = "NOT_AVAILABLE";

    /** A capsule as a recipient sees it ({@code RecipientCapsule}). */
    public record RecipientCapsule(UUID id, String ownerName, boolean available, @Nullable byte[] encryptedTitle,
            @Nullable Instant availableFrom) {
    }

    /** What rebuilds the capsule key ({@code RecipientCapsuleKeys}). */
    public record Keys(UUID id, int keyVersion, byte[] encryptedTitle, List<byte[]> sealedShares) {
    }

    private final ActivationStore store;
    private final ReleaseStore releases;
    private final ActivationSettingsService settings;
    private final OwnerChannels channels;
    private final CapsuleCatalog capsules;
    private final ShareVault shares;
    private final TrustNetwork trust;
    private final Outbox outbox;
    private final WebOrigins origins;
    private final BusinessClock business;
    private final SecurityClock security;
    private final String botUsername;

    Release(ActivationStore store, ReleaseStore releases, ActivationSettingsService settings, OwnerChannels channels,
            CapsuleCatalog capsules, ShareVault shares, TrustNetwork trust, Outbox outbox,
            WebOrigins origins, BusinessClock business, SecurityClock security,
            @Value("${dl.telegram.bot-username}") String botUsername) {
        this.store = store;
        this.releases = releases;
        this.settings = settings;
        this.channels = channels;
        this.capsules = capsules;
        this.shares = shares;
        this.trust = trust;
        this.outbox = outbox;
        this.origins = origins;
        this.business = business;
        this.security = security;
        this.botUsername = botUsername;
    }

    /** Enough confirmations: the waiting period starts with its first notice to the owner. */
    void startWaiting(ActivationStore.Process process) {
        Instant now = business.now();
        ActivationStore.Process waiting = process.withState("WAITING_PERIOD", null).withDue(null, null)
                .waiting(now.plus(waitingPeriod(process.ownerId())), false);
        store.audit(process.ownerId(), now, "STATE_CHANGED", process.state(), "WAITING_PERIOD", null, null);
        outbox.drop(process.ownerId(), ProcessDeliveries.CONFIRMATION_REQUEST, ProcessDeliveries.CONFIRMATION_CHANGED);
        releases.requestsDone(process.ownerId());
        notice(waiting);
    }

    /** WAITING_NOTICE: tells the owner on every channel and decides whether the countdown runs (FR-NOT-14). */
    void notice(ActivationStore.Process process) {
        UUID ownerId = process.ownerId();
        Instant now = business.now();
        ActivationStore.Owner owner = store.owner(ownerId);
        ReleaseTexts texts = ReleaseTexts.of(owner.language());
        boolean interrupted = process.waitingPaused() || LateEvents.late(process.dueAt(), business);
        Instant endsAt = interrupted ? now.plus(waitingPeriod(ownerId))
                : Objects.requireNonNull(process.waitingEndsAt());
        Message message = Message.toOwner(ProcessDeliveries.WAITING_NOTICE, ownerId)
                .about(process.activationId(), null, null);
        Outbox.Sent sent = outbox.sendNow(message, waitingContents(ownerId, texts, endsAt));
        sent.attempts().forEach(attempt -> store.auditAttempt(ownerId, now, "NOTICE_SENT", attempt.channel(), 1,
                attempt.accepted(), null, null));
        ActivationStore.Process told = process.withMessage(message.id(), null);
        if (sent.accepted()) {
            counting(told, endsAt, now);
            return;
        }
        store.save(told.withFault(true).waiting(process.waitingEndsAt(), true)
                .withDue("WAITING_NOTICE", now.plus(NOTICE_RETRY)), security.now());
    }

    /**
     * The texts of a retry of the waiting notice. While the countdown is paused, the full waiting period counts from this
     * attempt (FR-NOT-14); once a channel has taken the notice, the others name the end that already counts.
     */
    DeliveryListener.Fresh freshNotice(Message message) {
        UUID ownerId = Objects.requireNonNull(message.ownerId());
        ActivationStore.Process process = store.find(ownerId);
        Instant endsAt = process.waitingPaused() ? business.now().plus(waitingPeriod(ownerId))
                : Objects.requireNonNull(process.waitingEndsAt());
        return new DeliveryListener.Fresh(
                waitingContents(ownerId, ReleaseTexts.of(store.owner(ownerId).language()), endsAt), endsAt);
    }

    /**
     * A retry of the waiting notice was accepted. When the countdown is paused because no channel had taken this
     * notice, it runs until the end that the notice names. Runs under the owner lock.
     */
    void noticeTaken(Message message, Instant endsAt) {
        ActivationStore.Process process = store.find(Objects.requireNonNull(message.ownerId()));
        if (message.id().equals(process.messageId()) && "WAITING_PERIOD".equals(process.state())
                && process.waitingPaused()) {
            counting(process, endsAt, endsAt.minus(waitingPeriod(process.ownerId())));
        }
    }

    // The owner is told: the countdown runs until endsAt, with the next notice on the way.
    private void counting(ActivationStore.Process process, Instant endsAt, Instant now) {
        ActivationStore.Process next = process.withFault(false).waiting(endsAt, false);
        Instant nextNotice = now.plus(NOTICE_INTERVAL);
        store.save(nextNotice.isBefore(endsAt) ? next.withDue("WAITING_NOTICE", nextNotice)
                : next.withDue("WAITING_END", endsAt), security.now());
    }

    private List<Content> waitingContents(UUID ownerId, ReleaseTexts texts, Instant endsAt) {
        return ownerContents(ownerId, message(texts.waitingSubject,
                texts.waiting.formatted(format(ownerId, endsAt), cabinet())));
    }

    /** One message to the owner in the words of each channel; the Telegram message starts with the subject. */
    record OwnerMessage(String subject, String email, String telegram, String sms) {
    }

    /** The same text by email and Telegram; by SMS the subject and the address of the cabinet. */
    OwnerMessage message(String subject, String text) {
        return new OwnerMessage(subject, text, text, subject + ". " + cabinet());
    }

    /** The message for every channel the owner has: email, Telegram, SMS. */
    List<Content> ownerContents(UUID ownerId, OwnerMessage message) {
        List<Content> contents = new ArrayList<>();
        contents.add(Content.email(message.subject(), message.email()));
        if (channels.telegramUser(ownerId) != null) {
            contents.add(Content.telegram(message.subject() + "\n\n" + message.telegram()));
        }
        if (channels.phone(ownerId) != null) {
            contents.add(Content.sms(message.sms()));
        }
        return contents;
    }

    /**
     * Tells a person inside the transaction of the step, with a button to the Mini App; by SMS with the bot link when
     * Telegram does not take the message (FR-NOT-04). False when neither did; what failed for a while is tried again.
     */
    boolean tell(TrustNetwork.Contact contact, Message message, String text, @Nullable UUID capsuleId, Instant now) {
        Outbox.Sent sent = outbox.sendNow(message, personContents(contact, text));
        sent.attempts().forEach(attempt -> store.auditAttempt(contact.ownerId(), now, "NOTICE_SENT",
                attempt.channel(), 1, attempt.accepted(), contact.personId(), capsuleId));
        return sent.accepted();
    }

    /** The message to a person: Telegram first, and an SMS with the bot link in its place. */
    List<Content> personContents(TrustNetwork.Contact contact, String text) {
        ReleaseTexts texts = ReleaseTexts.of(String.valueOf(contact.language()));
        List<Content> contents = new ArrayList<>();
        contents.add(Content.telegramApp(text, texts.openButton, origins.primary() + "/mini"));
        if (contact.phone() != null) {
            contents.add(Content.sms(text + texts.smsBot.formatted("https://t.me/" + botUsername)));
        }
        return contents;
    }

    /**
     * WAITING_END: the release, unless the countdown waits for a confirmed notice. A late end is a notice instead,
     * and that notice starts the full waiting period again.
     */
    void end(ActivationStore.Process process) {
        if (LateEvents.late(process.dueAt(), business)) {
            notice(process);
            return;
        }
        if (process.waitingPaused()) {
            store.save(process.withDue("WAITING_NOTICE", business.now()), security.now());
            return;
        }
        release(process);
    }

    private void release(ActivationStore.Process process) {
        UUID ownerId = process.ownerId();
        Instant now = business.now();
        List<CapsuleCatalog.Committed> committed = capsules.committedOf(ownerId);
        Map<UUID, ShareVault.ShareSetState> sets = shares.find(committed.stream().map(CapsuleCatalog.Committed::id)
                .toList());
        for (CapsuleCatalog.Committed capsule : committed) {
            // Only recipients with enough shares of their own can rebuild the key; the others get nothing (review of
            // #63). What is enough was fixed when the key was split, whatever the owner's k is now.
            int k = sets.get(capsule.id()).k();
            List<UUID> eligible = capsule.recipientIds().stream().filter(recipient -> releases.sharesFor(ownerId,
                    process.activationId(), capsule.id(), capsule.keyVersion(), recipient).size() >= k).sorted()
                    .toList();
            if (!eligible.isEmpty()) {
                releases.release(capsule.id(), ownerId, process.activationId(),
                        now.plus(Duration.ofDays(capsule.releaseDelayDays())), eligible);
            }
        }
        store.save(process.withState("RELEASED", null).waiting(process.waitingEndsAt(), false)
                .withMessage(null, null).withDue(null, null), security.now());
        outbox.drop(ownerId, ProcessDeliveries.WAITING_NOTICE);
        store.audit(ownerId, now, "STATE_CHANGED", "WAITING_PERIOD", "RELEASED", null, null);
    }

    /**
     * CAPSULE_AVAILABLE: the capsule's delay ended. Each recipient it was released to is told once (FR-NOT-06); a
     * recipient whose notice no channel accepted is tried again every hour for 7 days.
     */
    void available(UUID ownerId, UUID capsuleId) {
        ReleaseStore.Released released = releases.released(capsuleId).orElse(null);
        if (released == null || released.notified()) {
            return;
        }
        Instant now = business.now();
        if (released.nextNoticeAt() == null) {
            store.auditAbout(ownerId, now, "CAPSULE_AVAILABLE", null, null, null, capsuleId);
        }
        String ownerName = ownerName(ownerId);
        Map<UUID, TrustNetwork.Contact> contacts = trust.contacts(ownerId).stream()
                .collect(Collectors.toMap(TrustNetwork.Contact::personId, contact -> contact));
        for (UUID personId : releases.notToldYet(capsuleId)) {
            TrustNetwork.Contact recipient = contacts.get(personId);
            if (recipient == null) {
                // The person gave up the role meanwhile: nobody to tell.
                releases.told(capsuleId, personId, now);
                continue;
            }
            ReleaseTexts texts = ReleaseTexts.of(String.valueOf(recipient.language()));
            Message message = Message.toPerson(ProcessDeliveries.CAPSULE_AVAILABLE, ownerId, personId)
                    .about(released.activationId(), null, capsuleId);
            if (tell(recipient, message, texts.capsuleAvailable.formatted(ownerName), capsuleId, now)) {
                releases.told(capsuleId, personId, now);
            }
        }
        if (releases.notToldYet(capsuleId).isEmpty()
                || !now.isBefore(released.availableAt().plus(RECIPIENT_NOTICE_LIMIT))) {
            releases.markNotified(capsuleId);
        } else {
            releases.nextNotice(capsuleId, now.plus(NOTICE_RETRY));
        }
    }

    // Recipients (FR-TRU-08, FR-TRU-09)

    /** {@code GET /mini/capsules}: the capsules released to this Telegram user, by any owner. */
    @Transactional(readOnly = true)
    public List<RecipientCapsule> recipientCapsules(long telegramUserId) {
        Instant now = business.now();
        List<RecipientCapsule> list = new ArrayList<>();
        for (TrustNetwork.Contact contact : trust.contactsOf(telegramUserId)) {
            if (!contact.recipient()) {
                continue;
            }
            for (CapsuleCatalog.Committed capsule : capsules.committedOf(contact.ownerId())) {
                released(contact, capsule).ifPresent(released -> {
                    boolean available = !released.availableAt().isAfter(now);
                    list.add(new RecipientCapsule(capsule.id(), ownerName(contact.ownerId()), available,
                            available ? capsule.encryptedTitle() : null, available ? null : released.availableAt()));
                });
            }
        }
        list.sort(Comparator.comparing(RecipientCapsule::id));
        return list;
    }

    /** {@code GET /mini/capsules/{id}}: 404 unless it was released to this user, 403 before its date. */
    @Transactional(readOnly = true)
    public Keys keys(long telegramUserId, UUID capsuleId) {
        Access access = access(telegramUserId, capsuleId);
        return new Keys(capsuleId, access.capsule().keyVersion(), access.capsule().encryptedTitle(),
                List.copyOf(sharesOf(access).values()));
    }

    /** The shares this recipient has now, by the trusted person who sent each. */
    Map<UUID, byte[]> sharesOf(Access access) {
        return releases.sharesFor(access.contact().ownerId(), access.released().activationId(), access.capsule().id(),
                access.capsule().keyVersion(), access.contact().personId());
    }

    /**
     * The new shares this trusted person was asked for after the release and can still send (FR-CRY-15): their own
     * share is sealed to the key they have, and the recipient's key is VERIFIED.
     */
    Set<ReleaseStore.ShareRequest> shareRequests(TrustNetwork.Contact me) {
        Set<ReleaseStore.ShareRequest> open = me.trustedPerson() ? releases.openRequestsOf(me.personId()) : Set.of();
        if (open.isEmpty()) {
            return open;
        }
        Map<UUID, ShareVault.Held> held = shares.heldBy(me.personId());
        Set<UUID> verified = trust.contacts(me.ownerId()).stream()
                .filter(contact -> contact.recipient() && "VERIFIED".equals(contact.keyStatus()))
                .map(TrustNetwork.Contact::personId).collect(Collectors.toSet());
        return open.stream().filter(request -> held.containsKey(request.capsuleId())
                && Arrays.equals(held.get(request.capsuleId()).sealedToKey(), me.currentKey())
                && verified.contains(request.recipientId())).collect(Collectors.toSet());
    }

    /** {@code GET /mini/capsules/{id}/content}: the same checks, then the ciphertext. */
    @Transactional(readOnly = true)
    public CapsuleCatalog.Content content(long telegramUserId, UUID capsuleId) {
        access(telegramUserId, capsuleId);
        return capsules.content(capsuleId);
    }

    /**
     * How the Mini App shows this Telegram user's role with each owner ({@code MiniMe.roles.status}), by owner ID;
     * owners not in the map are ACCEPTED.
     */
    @Transactional(readOnly = true)
    public Map<UUID, String> roleStatuses(long telegramUserId) {
        Instant now = business.now();
        return trust.contactsOf(telegramUserId).stream().collect(Collectors.toMap(TrustNetwork.Contact::ownerId,
                contact -> status(contact, now), (first, second) -> first));
    }

    private String status(TrustNetwork.Contact contact, Instant now) {
        ActivationStore.Process process = store.find(contact.ownerId());
        if (contact.trustedPerson() && ("AWAITING_CONFIRMATION".equals(process.state())
                || "WAITING_PERIOD".equals(process.state()))) {
            return releases.confirmed(contact.ownerId(), process.activationId(), contact.personId()) ? "CONFIRMED"
                    : "AWAITING_CONFIRMATION".equals(process.state()) ? "CONFIRMATION_REQUESTED" : "ACCEPTED";
        }
        if ("RELEASED".equals(process.state()) && !shareRequests(contact).isEmpty()) {
            return "SHARE_REQUESTED";
        }
        if (contact.recipient() && "RELEASED".equals(process.state())) {
            boolean any = capsules.committedOf(contact.ownerId()).stream()
                    .anyMatch(capsule -> released(contact, capsule)
                            .filter(released -> !released.availableAt().isAfter(now)).isPresent());
            if (any) {
                return "CAPSULES_AVAILABLE";
            }
        }
        return "ACCEPTED";
    }

    record Access(TrustNetwork.Contact contact, CapsuleCatalog.Committed capsule,
            ReleaseStore.Released released) {
    }

    Access access(long telegramUserId, UUID capsuleId) {
        CapsuleCatalog.Committed capsule = capsules.byId(capsuleId).orElseThrow(ApiException::notFound);
        TrustNetwork.Contact contact = trust.contactsOf(telegramUserId).stream()
                .filter(candidate -> candidate.ownerId().equals(capsule.ownerId()) && candidate.recipient())
                .findFirst().orElseThrow(ApiException::notFound);
        ReleaseStore.Released released = released(contact, capsule).orElseThrow(ApiException::notFound);
        if (released.availableAt().isAfter(business.now())) {
            throw new ApiException(HttpStatus.FORBIDDEN, NOT_AVAILABLE, null);
        }
        return new Access(contact, capsule, released);
    }

    // Released to this recipient: they had k shares of their own when the capsule was released (review of #63).
    private Optional<ReleaseStore.Released> released(TrustNetwork.Contact contact, CapsuleCatalog.Committed capsule) {
        if (!capsule.recipientIds().contains(contact.personId())) {
            return Optional.empty();
        }
        return releases.released(capsule.id())
                .filter(released -> releases.releasedTo(capsule.id(), contact.personId()));
    }

    private Duration waitingPeriod(UUID ownerId) {
        Duration period = Duration.ofDays(settings.settings(ownerId).waitingPeriodDays());
        Duration minimum = business.minimumWindow();
        return period.compareTo(minimum) >= 0 ? period : minimum;
    }

    private String ownerName(UUID ownerId) {
        String name = store.owner(ownerId).name();
        return name == null ? "" : name;
    }

    private String format(UUID ownerId, Instant at) {
        ZoneId zone = ZoneId.of(settings.settings(ownerId).timeZone());
        return DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").format(at.atZone(zone));
    }

    String cabinet() {
        return origins.primary() + "/";
    }

}
