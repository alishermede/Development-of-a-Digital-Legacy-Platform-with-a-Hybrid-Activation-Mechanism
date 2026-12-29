package kz.dlp.trust;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import kz.dlp.notifications.Content;
import kz.dlp.notifications.Message;
import kz.dlp.notifications.Outbox;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.security.WebOrigins;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The regular key check (FR-CRY-10, FR-TRU-07), by the real clock and once per Telegram user, whatever the number of
 * their owners. 180 days after the last successful check, or after the key was registered, the bot sends a button that
 * opens the Mini App. A check that succeeds meanwhile answers it. Without a reaction the person is reminded once after
 * 7 days, and 7 days later their owners are told once; the next request comes 180 days after this one. A failed check
 * is a reaction: the owners were told of it at once (FR-NOT-05).
 *
 * <p>Every step is claimed in one statement, and its message stored in the same transaction, before it is sent. So a
 * step is never done twice. A message has the retries of {@link Outbox} and is not tried again before the next step: a
 * blocked bot costs two calls in 180 days.
 */
@Component
public class KeyCheckReminders {

    /** People are written to only from 10:00 to 18:00 in Kazakhstan; the system does not know the person's zone. */
    static final ZoneId ZONE = ZoneId.of("Asia/Almaty");
    static final int FROM_HOUR = 10;
    static final int TO_HOUR = 18;

    /** The Mini App runs the check at once when it is opened at this address (contract, "The person's key"). */
    static final String MINI_APP_PATH = "/mini?key-check=1";

    private static final Logger LOG = LoggerFactory.getLogger(KeyCheckReminders.class);

    private final PersonRepository persons;
    private final PersonNotices notices;
    private final InvitationLinks links;
    private final Outbox outbox;
    private final WebOrigins origins;
    private final OwnerLock ownerLock;
    private final TransactionTemplate transaction;
    private final SecurityClock clock;

    KeyCheckReminders(PersonRepository persons, PersonNotices notices, InvitationLinks links,
            Outbox outbox, WebOrigins origins, OwnerLock ownerLock, TransactionTemplate transaction, SecurityClock clock) {
        this.persons = persons;
        this.notices = notices;
        this.links = links;
        this.outbox = outbox;
        this.ownerLock = ownerLock;
        this.transaction = transaction;
        this.origins = origins;
        this.clock = clock;
    }

    /** Sends everything that is due now, unless it is night. */
    public void send() {
        int hour = clock.now().atZone(ZONE).getHour();
        if (hour < FROM_HOUR || hour >= TO_HOUR) {
            return;
        }
        for (PersonRepository.KeyCheckStep step : PersonRepository.KeyCheckStep.values()) {
            for (PersonRepository.KeyHolder holder : persons.keyChecksDue(step, clock.now())) {
                try {
                    step(step, holder);
                } catch (RuntimeException failed) {
                    // One person's failure does not stop the others; no value goes into the log (NFR-SEC-07).
                    LOG.error("A key check message failed: {}", failed.getClass().getName());
                }
            }
        }
    }

    private void step(PersonRepository.KeyCheckStep step, PersonRepository.KeyHolder holder) {
        UUID message = transaction.execute(status -> take(step, holder));
        if (message != null) {
            outbox.send(message);
        }
    }

    // Claims the step and stores its message; null when nothing is left to send here.
    private @Nullable UUID take(PersonRepository.KeyCheckStep step, PersonRepository.KeyHolder holder) {
        if (step == PersonRepository.KeyCheckStep.TELL_OWNERS) {
            // Before the contact, as in PersonKeys: a stored notice locks the row of its owner. The other steps write
            // to the person only.
            ownerLock.lockAll(persons.links(holder.contactId()).stream().map(PersonRepository.Link::ownerId).toList());
        }
        if (!persons.claimKeyCheckStep(step, holder.contactId(), clock.now())) {
            return null;
        }
        if (step == PersonRepository.KeyCheckStep.TELL_OWNERS) {
            persons.linksBeforeTheRequest(holder.contactId()).forEach(notices::keyCheckMissed);
            return null;
        }
        KeyCheckTexts texts = KeyCheckTexts.of(holder.language());
        String text = step == PersonRepository.KeyCheckStep.ASK ? texts.request : texts.reminder;
        // Telegram first; an SMS with the bot link when Telegram does not take the message (section 13.1).
        List<Content> contents = new ArrayList<>();
        contents.add(Content.telegramApp(text, texts.button, origins.primary() + MINI_APP_PATH));
        if (holder.phone() != null) {
            contents.add(Content.sms(text + texts.smsBot.formatted(links.bot())));
        }
        Message message = Message.toContact(TrustDeliveries.KEY_CHECK, holder.contactId());
        outbox.store(message, contents);
        return message.id();
    }
}
