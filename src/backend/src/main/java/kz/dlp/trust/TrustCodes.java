package kz.dlp.trust;

/** Problem codes of the person operations (contract v0.5.0). */
final class TrustCodes {

    static final String PERSON_EXISTS = "PERSON_EXISTS";
    static final String LIMIT_REACHED = "LIMIT_REACHED";
    static final String RECIPIENT_IN_USE = "RECIPIENT_IN_USE";
    static final String INVITATION_ACCEPTED = "INVITATION_ACCEPTED";
    static final String INVITATION_CLOSED = "INVITATION_CLOSED";
    static final String KEY_CHANGED = "KEY_CHANGED";

    private TrustCodes() {
    }
}
