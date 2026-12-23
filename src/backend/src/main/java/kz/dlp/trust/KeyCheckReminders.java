package kz.dlp.trust;

import java.time.Instant;
import java.time.ZoneId;
import kz.dlp.notifications.SmsGateway;
import kz.dlp.notifications.TelegramMessenger;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.security.WebOrigins;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The regular key check (FR-CRY-10, FR-TRU-07), by the real clock and once per Telegram user, whatever the number of
 * their owners. 180 days after the last successful check, or after the key was registered, the bot sends a button that
 * opens the Mini App. A check that succeeds meanwhile answers it. Without a reaction the person is reminded once after
 * 7 days, and 7 days later their owners are told once; the next request comes 180 days after this one. A failed check
 * is a reaction: the owners were told of it at once (FR-NOT-05).
 *
 * <p>Every step is claimed in one statement before its message is sent. So it is never sent twice, and a message that
 * nobody accepted is not tried again before the next step: a blocked bot costs two calls in 180 days.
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
    private final TelegramMessenger telegram;
    private final SmsGateway sms;
    private final WebOrigins origins;
    private final SecurityClock clock;

    KeyCheckReminders(PersonRepository persons, PersonNotices notices, InvitationLinks links,
            TelegramMessenger telegram, SmsGateway sms, WebOrigins origins, SecurityClock clock) {
        this.persons = persons;
        this.notices = notices;
        this.links = links;
        this.telegram = telegram;
        this.sms = sms;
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
        Instant now = clock.now();
        if (!persons.claimKeyCheckStep(step, holder.contactId(), now)) {
            return;
        }
        KeyCheckTexts texts = KeyCheckTexts.of(holder.language());
        switch (step) {
            case ASK -> tell(holder, texts.request, texts);
            case REMIND -> tell(holder, texts.reminder, texts);
            case TELL_OWNERS -> persons.linksBeforeTheRequest(holder.contactId()).forEach(notices::keyCheckMissed);
        }
    }

    // Telegram first; an SMS with the bot link when Telegram does not take the message (section 13.1).
    private void tell(PersonRepository.KeyHolder holder, String text, KeyCheckTexts texts) {
        boolean accepted = telegram.sendWithAppButton(holder.telegramUserId(), text, texts.button,
                origins.primary() + MINI_APP_PATH).accepted();
        if (!accepted && holder.phone() != null) {
            sms.send(holder.phone(), text + texts.smsBot.formatted(links.bot()));
        }
    }
}
