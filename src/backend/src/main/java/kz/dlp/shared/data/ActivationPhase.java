package kz.dlp.shared.data;

import java.util.UUID;
import kz.dlp.shared.error.ApiException;
import kz.dlp.shared.error.ProblemCodes;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Whether an owner may change capsules, persons, settings and channels (contract, "Conventions"): not in
 * CHECK_IN_PENDING, AWAITING_CONFIRMATION and WAITING_PERIOD ({@code ACTIVATION_IN_PROGRESS}), and never after the
 * release ({@code RELEASED}). Reads the activation module's tables, because every module that changes the
 * configuration must ask and the activation module depends on them. Call it after {@link OwnerLock}: the activation
 * engine takes the same lock before a transition.
 */
@Component
public class ActivationPhase {

    static final String REKEY_REQUIRED = "REKEY_REQUIRED";

    private final JdbcClient jdbc;

    ActivationPhase(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void requireChangesAllowed(UUID ownerId) {
        String state = jdbc.sql("select state from activation_process where owner_id = ?").param(ownerId)
                .query(String.class).optional().orElse("NOT_ARMED");
        switch (state) {
            case "CHECK_IN_PENDING", "AWAITING_CONFIRMATION", "WAITING_PERIOD" ->
                    throw ApiException.conflict(ProblemCodes.ACTIVATION_IN_PROGRESS, null);
            case "RELEASED" -> throw ApiException.conflict(ProblemCodes.RELEASED, null);
            default -> {
            }
        }
    }

    /**
     * 409 {@code REKEY_REQUIRED} while new capsule keys are required after a cancellation: a re-split would keep a key
     * that the trusted persons may already have rebuilt (contract, commitCapsuleShares; FR-CRY-18).
     */
    public void requireNoRekey(UUID ownerId) {
        boolean cancelled = jdbc.sql("select rekey_required from activation_process where owner_id = ?")
                .param(ownerId).query(Boolean.class).optional().orElse(false);
        if (cancelled && rekeyPending(ownerId)) {
            throw ApiException.conflict(REKEY_REQUIRED, null);
        }
    }

    /** Whether a capsule still has the key version it had at the last cancellation. */
    public boolean rekeyPending(UUID ownerId) {
        return jdbc.sql("""
                select exists (select 1 from rekey_baseline b join capsule c on c.id = b.capsule_id
                                where b.owner_id = ? and c.key_version <= b.key_version)""")
                .param(ownerId).query(Boolean.class).single();
    }
}
