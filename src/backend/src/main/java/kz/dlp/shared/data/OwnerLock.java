package kz.dlp.shared.data;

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

    /** Locks the owner; 401 if the account was deleted in the meantime, which also ended its sessions. */
    public void lock(UUID ownerId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The owner lock needs a transaction");
        }
        jdbc.sql("select id from owner where id = ? for update").param(ownerId).query(UUID.class).optional()
                .orElseThrow(ApiException::unauthenticated);
    }
}
