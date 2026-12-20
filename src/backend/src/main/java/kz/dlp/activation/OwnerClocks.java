package kz.dlp.activation;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import kz.dlp.shared.clock.BusinessClock;
import kz.dlp.shared.clock.DemoBusinessClock;
import kz.dlp.shared.data.OwnerLock;
import kz.dlp.shared.error.ApiException;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The owner's clock (contract v0.9.0, "The owner's clock"): a tester moves only their own process forward. The events
 * that fall within a move are processed one by one, each at its own moment, so the process goes through the same
 * steps as when the time really passes. Only {@code OwnerClockController} of the demo profile calls it.
 */
@Service
class OwnerClocks {

    /** A guard against a process that schedules events without end. */
    static final int MAX_EVENTS = 100;

    static final String NOTHING_SCHEDULED = "NOTHING_SCHEDULED";

    record View(Instant now, BigDecimal speed, Duration movedBy, @Nullable Next next) {
    }

    /** The next event with its type of the contract and its business time. */
    record Next(String type, Instant at) {
    }

    private final ActivationStore store;
    private final OwnerClockStore moves;
    private final ActivationEngine engine;
    private final OwnerLock ownerLock;
    private final TransactionTemplate transaction;
    private final BusinessClock business;

    OwnerClocks(ActivationStore store, OwnerClockStore moves, ActivationEngine engine, OwnerLock ownerLock,
            TransactionTemplate transaction, BusinessClock business) {
        this.store = store;
        this.moves = moves;
        this.engine = engine;
        this.ownerLock = ownerLock;
        this.transaction = transaction;
        this.business = business;
    }

    View view(UUID ownerId) {
        Optional<ActivationStore.Due> next = store.nextDueOf(ownerId);
        BigDecimal speed = business instanceof DemoBusinessClock demo ? demo.speed() : BigDecimal.ONE;
        return new View(business.now(), speed, moves.moved(ownerId),
                next.map(due -> new Next(type(due.event()), due.dueAt())).orElse(null));
    }

    /**
     * Moves the process forward by whole days; the events within them are processed in order. With nothing scheduled
     * it refuses before recording any move: the time of a process that waits for nothing would only grow
     * {@code movedBy}.
     */
    View advance(UUID ownerId, int days) {
        Boolean scheduled = transaction.execute(status -> {
            store.lockDueEvents();
            ownerLock.lock(ownerId);
            return store.nextDueOf(ownerId).isPresent();
        });
        if (!Boolean.TRUE.equals(scheduled)) {
            throw ApiException.conflict(NOTHING_SCHEDULED, null);
        }
        Duration remaining = Duration.ofDays(days);
        int processed = 0;
        while (processed < MAX_EVENTS) {
            Duration moved = step(ownerId, remaining);
            if (moved == null) {
                Duration rest = remaining;
                inTransaction(ownerId, () -> moves.move(ownerId, rest));
                break;
            }
            remaining = remaining.minus(moved);
            processed++;
        }
        return view(ownerId);
    }

    /** Moves the process exactly to its next event and processes it. */
    View toNextEvent(UUID ownerId) {
        if (step(ownerId, null) == null) {
            throw ApiException.conflict(NOTHING_SCHEDULED, null);
        }
        return view(ownerId);
    }

    /**
     * One event: under the lock of due events and the owner lock, in this order as in {@link DueEvents}, moves the
     * process to the next event and processes it. Returns the move, or null when no event falls within the limit.
     */
    private @Nullable Duration step(UUID ownerId, @Nullable Duration limit) {
        return transaction.execute(status -> {
            store.lockDueEvents();
            ownerLock.lock(ownerId);
            Optional<ActivationStore.Due> next = store.nextDueOf(ownerId);
            if (next.isEmpty()) {
                return null;
            }
            ActivationStore.Due due = next.get();
            Instant now = business.now();
            Duration until = due.dueAt().isAfter(now) ? Duration.between(now, due.dueAt()) : Duration.ZERO;
            if (limit != null && until.compareTo(limit) > 0) {
                return null;
            }
            moves.move(ownerId, until);
            engine.process(new ActivationStore.Due(ownerId, due.event(), due.dueAt().minus(until), due.capsuleId()));
            return until;
        });
    }

    private void inTransaction(UUID ownerId, Runnable work) {
        transaction.executeWithoutResult(status -> {
            store.lockDueEvents();
            ownerLock.lock(ownerId);
            work.run();
        });
    }

    /** Event types of the engine as the contract names them. */
    static String type(String event) {
        return switch (event) {
            case "SEND_SCHEDULED" -> "SCHEDULED_CHECK_IN";
            case "SEND_REPEATED" -> "REPEATED_CHECK_IN";
            case "SEND_FINAL" -> "FINAL_CHECK_IN";
            case "FINAL_EXPIRED" -> "CHECK_INS_EXPIRED";
            case "WAITING_NOTICE", "WAITING_END", "CAPSULE_AVAILABLE" -> event;
            default -> throw new IllegalStateException("An event without a contract type: " + event);
        };
    }

    /** ISO 8601 with days, as the contract shows it: P7D, P1DT2H30M. */
    static String iso(Duration duration) {
        long days = duration.toDays();
        Duration rest = duration.minusDays(days);
        return "P" + days + "D" + (rest.isZero() ? "" : rest.toString().substring(1));
    }
}
