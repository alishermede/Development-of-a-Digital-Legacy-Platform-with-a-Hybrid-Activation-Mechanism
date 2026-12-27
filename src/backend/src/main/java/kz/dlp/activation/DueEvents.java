package kz.dlp.activation;

import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.DueEventProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Processes the due events of all owners (ADR 0003, ADR 0005 point 5): one event per transaction, each under the
 * PostgreSQL advisory lock of due events, always the first in the order of the contract (due time, owner ID, event
 * type). The periodic job and {@code /dev/clock/advance} may call it at the same time; the lock lets only one process
 * an event at a time, so the order is the same from run to run.
 *
 * <p>An event that fails stays due. Its owner is left out for the rest of the run, so the events of one owner keep
 * their order and the other owners do not wait; the next run tries the owner again.
 */
@Component
class DueEvents implements DueEventProcessor {

    /** A guard against an event that never leaves the queue. */
    static final int MAX_PER_RUN = 10_000;

    private static final Logger LOG = LoggerFactory.getLogger(DueEvents.class);

    private final ActivationStore store;
    private final ActivationEngine engine;
    private final TransactionTemplate transaction;
    private final BusinessClock clock;

    DueEvents(ActivationStore store, ActivationEngine engine, TransactionTemplate transaction, BusinessClock clock) {
        this.store = store;
        this.engine = engine;
        this.transaction = transaction;
        this.clock = clock;
    }

    @Override
    public Optional<Instant> nextDueAt() {
        return store.nextDueTimeAfter(clock.now());
    }

    @Override
    public int processDue() {
        int processed = 0;
        Set<UUID> failedOwners = new HashSet<>();
        AtomicReference<UUID> current = new AtomicReference<>();
        while (processed + failedOwners.size() < MAX_PER_RUN) {
            boolean more;
            current.set(null);
            try {
                more = Boolean.TRUE.equals(transaction.execute(status -> {
                    store.lockDueEvents();
                    Optional<ActivationStore.Due> next = store.nextDue(clock.now(), failedOwners);
                    next.ifPresent(due -> current.set(due.ownerId()));
                    next.ifPresent(engine::process);
                    return next.isPresent();
                }));
            } catch (RuntimeException failed) {
                // Values of the event stay out of the log (NFR-SEC-07); the next run tries again.
                LOG.error("A due event failed: {}", failed.getClass().getName());
                if (current.get() == null) {
                    // Not an event but the read of the queue failed, for example without a database.
                    return processed;
                }
                failedOwners.add(current.get());
                continue;
            }
            if (!more) {
                return processed;
            }
            processed++;
        }
        return processed;
    }
}
