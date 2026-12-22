package kz.dlp.trust;

import java.util.UUID;

/**
 * An owner's trusted persons or their keys changed: a role, a removal, a declined role, a lost or new key. Published
 * in the transaction of the change; the activation module checks after the commit whether the process still
 * has enough trusted persons who can confirm (section 7.5).
 */
public record TrustChanged(UUID ownerId) {
}
