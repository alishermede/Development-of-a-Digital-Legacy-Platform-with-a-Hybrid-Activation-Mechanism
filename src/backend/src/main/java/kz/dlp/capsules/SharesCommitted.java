package kz.dlp.capsules;

import java.util.UUID;

/**
 * An owner committed the shares of a capsule. Handled in the transaction of the commit, under the owner lock: the
 * activation module saves the k in force, which until the first commit is only a default.
 */
public record SharesCommitted(UUID ownerId) {
}
