package kz.dlp.trust;

import java.util.List;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.data.OwnerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes the name and phone of invitations that expired without an answer (FR-INV-08), by the real clock. The
 * periodic job runs it every hour, so they are gone well within the 24 hours of the requirement. The entry stays in
 * the owner's list as EXPIRED without a name; the owner is not notified. It works in every state of the activation:
 * the person never accepted, so nothing of the process depends on them.
 */
@Component
public class UnansweredInvitations {

    private static final Logger LOG = LoggerFactory.getLogger(UnansweredInvitations.class);

    private final PersonRepository persons;
    private final OwnerLock ownerLock;
    private final TransactionTemplate transaction;
    private final SecurityClock clock;

    UnansweredInvitations(PersonRepository persons, OwnerLock ownerLock, TransactionTemplate transaction,
            SecurityClock clock) {
        this.persons = persons;
        this.ownerLock = ownerLock;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** One transaction per invitation, so a failure keeps the others going; how many were deleted. */
    public int erase() {
        int erased = 0;
        for (PersonRepository.Expired expired : persons.expiredInvitations(clock.now())) {
            try {
                erased += Boolean.TRUE.equals(transaction.execute(status -> erase(expired))) ? 1 : 0;
            } catch (RuntimeException failed) {
                // The next run tries again; no value of the row goes into the log (NFR-SEC-07).
                LOG.error("An expired invitation could not be erased: {}", failed.getClass().getName());
            }
        }
        return erased;
    }

    // Under the owner lock, read again: the owner may have resent or removed the invitation meanwhile.
    private boolean erase(PersonRepository.Expired expired) {
        ownerLock.lockAll(List.of(expired.ownerId()));
        if (!persons.isExpired(expired.personId(), clock.now())) {
            return false;
        }
        persons.expire(expired.personId());
        return true;
    }
}
