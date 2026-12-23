package kz.dlp.activation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.dlp.notifications.Content;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.crypto.Tokens;
import kz.dlp.shared.data.ActivationPhase;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The owner's channels for check-ins and notices (contract, "The owner's channels"; FR-ACT-02). Telegram is bound with
 * a single-use bot link that the owner opens in their own Telegram; the SMS number is verified with a 6-digit code.
 * Links and codes use the real clock, and each costs a message, so at most one of each a minute and 10 of each in
 * 24 hours: a mistyped number costs a minute, not a day.
 */
@Service
public class OwnerChannels {

    /** The start parameter of the owner's bot link before the token. */
    public static final String START_PREFIX = "own_";

    static final Duration LINK_LIFETIME = Duration.ofMinutes(15);
    static final Duration CODE_LIFETIME = Duration.ofMinutes(10);
    static final int CODE_ATTEMPTS = 5;
    static final Duration REQUEST_INTERVAL = Duration.ofMinutes(1);
    static final int MAX_REQUESTS = 10;
    static final Duration REQUEST_WINDOW = Duration.ofHours(24);
    static final String WRONG_CODE = "WRONG_CODE";

    private static final SecureRandom RANDOM = new SecureRandom();

    /** What the owner's session shows ({@code OwnerSession.telegramLinked}, {@code phoneMasked}). */
    public record View(boolean telegramLinked, @Nullable String phoneMasked) {
    }

    /** {@code OwnerTelegramLink}. */
    public record TelegramLink(String botLink, Instant expiresAt) {
    }

    /** {@code PhoneCodeSent}. */
    public record CodeSent(boolean smsSent, Instant expiresAt) {
    }

    /** The result of Start with an owner's link. */
    public enum Binding {
        BOUND,
        /** The link is unknown, used, replaced or expired. */
        GONE,
        /** This Telegram account already belongs to another owner. */
        TAKEN
    }

    private final OwnerChannelStore store;
    private final Outbox outbox;
    private final OwnerLock ownerLock;
    private final ActivationPhase phase;
    private final SecurityClock clock;
    private final TransactionTemplate transaction;
    private final String botUsername;

    OwnerChannels(OwnerChannelStore store, Outbox outbox, OwnerLock ownerLock, ActivationPhase phase,
            SecurityClock clock, TransactionTemplate transaction,
            @Value("${dl.telegram.bot-username}") String botUsername) {
        this.store = store;
        this.outbox = outbox;
        this.ownerLock = ownerLock;
        this.phase = phase;
        this.clock = clock;
        this.transaction = transaction;
        this.botUsername = botUsername;
    }

    public View view(UUID ownerId) {
        String phone = store.phone(ownerId);
        return new View(store.telegramUser(ownerId) != null, phone == null ? null : masked(phone));
    }

    /** {@code POST /account/telegram-link}: a new link replaces the previous one. */
    @Transactional
    public TelegramLink createTelegramLink(UUID ownerId) {
        ownerLock.lock(ownerId);
        Instant now = clock.now();
        limit(ownerId, "TELEGRAM", now);
        Tokens.Issued token = Tokens.issue();
        Instant expiresAt = now.plus(LINK_LIFETIME);
        store.saveTelegramLink(ownerId, token.hash(), expiresAt);
        return new TelegramLink("https://t.me/" + botUsername + "?start=" + START_PREFIX + token.value(), expiresAt);
    }

    /** {@code DELETE /account/telegram-link}. */
    @Transactional
    public void unlinkTelegram(UUID ownerId) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        store.unbindTelegram(ownerId);
    }

    /**
     * Start with {@code own_<token>} in the bot: binds the owner to the Telegram account that pressed it. The owner
     * is locked before the link is used, in the order of {@link #createTelegramLink} and of an account deletion; the
     * link is read again under the lock, because either of them may have replaced or deleted it in the meantime.
     */
    @Transactional
    public Binding bindTelegram(String token, long telegramUserId) {
        byte[] hash = Tokens.hash(token);
        if (hash == null) {
            return Binding.GONE;
        }
        UUID ownerId = store.ownerOfTelegramLink(hash).orElse(null);
        if (ownerId == null) {
            return Binding.GONE;
        }
        // lockAll skips an account deleted in the meantime; its link is gone too.
        ownerLock.lockAll(List.of(ownerId));
        Instant now = clock.now();
        if (!store.useTelegramLink(ownerId, hash, now)) {
            return Binding.GONE;
        }
        Optional<UUID> other = store.ownerOfTelegramUser(telegramUserId);
        if (other.isPresent() && !other.get().equals(ownerId)) {
            return Binding.TAKEN;
        }
        store.bindTelegram(ownerId, telegramUserId, now);
        return Binding.BOUND;
    }

    /**
     * {@code PUT /account/phone}: stores the code, then sends it after the transaction; {@code smsSent} says whether
     * the gateway accepted the SMS.
     */
    public CodeSent requestPhoneCode(UUID ownerId, String phone) {
        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        Instant expiresAt = transaction.execute(status -> {
            ownerLock.lock(ownerId);
            Instant now = clock.now();
            limit(ownerId, "PHONE", now);
            Instant expires = now.plus(CODE_LIFETIME);
            store.savePhoneCode(ownerId, phone, codeHash(ownerId, code), expires);
            return expires;
        });
        String text = "kk".equals(store.ownerLanguage(ownerId))
                ? "MURA: нөмірді растау коды " + code + ". Оны ешкімге айтпаңыз."
                : "MURA: код подтверждения номера " + code + ". Никому его не сообщайте.";
        // Once, without retries: the owner waits for the code and can ask for another, which replaces this one.
        return new CodeSent(outbox.sendOnce(Message.toOwner(ProcessDeliveries.PHONE_CODE, ownerId), Content.sms(text),
                phone), expiresAt);
    }

    private enum Check { VERIFIED, WRONG, GONE }

    /**
     * {@code POST /account/phone/verify}. Counting the attempt, comparing the code and binding the number are one
     * transaction under the owner lock, which {@link #requestPhoneCode} takes too: a newer code can never come in
     * between, so an older code is compared with the newer one and fails (review of #62). A wrong attempt commits
     * its count; the 422 is thrown after the transaction.
     */
    public void verifyPhone(UUID ownerId, String code) {
        Check check = transaction.execute(status -> {
            ownerLock.lock(ownerId);
            Instant now = clock.now();
            OwnerChannelStore.PhoneCode sent = store.countAttempt(ownerId, now, CODE_ATTEMPTS).orElse(null);
            if (sent == null) {
                return Check.GONE;
            }
            if (!MessageDigest.isEqual(sent.codeHash(), codeHash(ownerId, code))) {
                return Check.WRONG;
            }
            store.verifyPhone(ownerId, sent.phone(), now);
            return Check.VERIFIED;
        });
        if (check == Check.GONE) {
            throw ApiException.gone();
        }
        if (check == Check.WRONG) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, WRONG_CODE, null);
        }
    }

    /** {@code DELETE /account/phone}. */
    @Transactional
    public void removePhone(UUID ownerId) {
        ownerLock.lock(ownerId);
        phase.requireChangesAllowed(ownerId);
        store.removePhone(ownerId);
    }

    /** The owner's Telegram account, or null; for check-ins and notices. */
    @Nullable Long telegramUser(UUID ownerId) {
        return store.telegramUser(ownerId);
    }

    /** The owner whose Telegram account this is, if any; for the check-in button. */
    Optional<UUID> ownerOfTelegramUser(long telegramUserId) {
        return store.ownerOfTelegramUser(telegramUserId);
    }

    /** The owner's verified SMS number, or null. */
    @Nullable String phone(UUID ownerId) {
        return store.phone(ownerId);
    }

    // Refused when either limit is reached; Retry-After is the longer of the two waits.
    private void limit(UUID ownerId, String kind, Instant now) {
        List<Instant> recent = store.requestsSince(ownerId, kind, now.minus(REQUEST_WINDOW));
        Duration wait = Duration.ZERO;
        if (!recent.isEmpty()) {
            wait = Duration.between(now, recent.getLast().plus(REQUEST_INTERVAL));
        }
        if (recent.size() >= MAX_REQUESTS) {
            Instant leaves = recent.get(recent.size() - MAX_REQUESTS).plus(REQUEST_WINDOW);
            wait = max(wait, Duration.between(now, leaves));
        }
        if (wait.isPositive()) {
            throw ApiException.rateLimited(wait);
        }
        store.recordRequest(ownerId, kind, now);
    }

    private static Duration max(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    // SHA-256 of the owner ID and the code: a code of one owner never fits another.
    private static byte[] codeHash(UUID ownerId, String code) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((ownerId + ":" + code).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // "+7 701 *** ** 67", as the cabinet shows the persons' numbers.
    static String masked(String phone) {
        return phone.substring(0, 2) + " " + phone.substring(2, 5) + " *** ** " + phone.substring(10);
    }
}
