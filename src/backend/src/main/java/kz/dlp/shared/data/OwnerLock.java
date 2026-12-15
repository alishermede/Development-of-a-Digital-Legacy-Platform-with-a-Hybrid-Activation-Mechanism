package kz.dlp.shared.data;

import java.util.Collection;
import java.util.TreeSet;
import java.util.UUID;
import kz.dlp.shared.error.ApiException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Locks the row of one owner until the transaction ends. Every change of an owner's persons, capsules, shares and
 * settings takes this lock first, so limits, recipient checks and the share rules are checked and written without
 * races between two tabs of the same owner. Owners do not wait for each other.
 */
@Component
public class OwnerLock {

    private final JdbcClient jdbc;

    OwnerLock(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Locks several owners in the order of their IDs, so two transactions that lock some of the same owners never
     * wait for each other in a circle. An owner deleted in the meantime is skipped. For changes of a person who is
     * linked to several owners, such as a lost key.
     */
    public void lockAll(Collection<UUID> ownerIds) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The owner lock needs a transaction");
        }
        for (UUID ownerId : new TreeSet<>(ownerIds)) {
            jdbc.sql("select id from owner where id = ? for update").param(ownerId).query(UUID.class).optional();
        }
    }

    /** Locks the owner; 401 if the account was deleted in the meantime, which also ended its sessions. */
    public void lock(UUID ownerId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The owner lock needs a transaction");
        }
        jdbc.sql("select id from owner where id = ? for update").param(ownerId).query(UUID.class).optional()
                .orElseThrow(ApiException::unauthenticated);
    }
}
