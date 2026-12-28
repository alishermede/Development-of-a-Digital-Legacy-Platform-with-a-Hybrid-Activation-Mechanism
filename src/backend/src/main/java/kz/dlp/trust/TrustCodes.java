package kz.dlp.trust;

/** Problem codes of the person and invitation operations (contract v0.7.0). */
final class TrustCodes {

    static final String PERSON_EXISTS = "PERSON_EXISTS";
    static final String LIMIT_REACHED = "LIMIT_REACHED";
    static final String RECIPIENT_IN_USE = "RECIPIENT_IN_USE";
    static final String INVITATION_ACCEPTED = "INVITATION_ACCEPTED";
    static final String INVITATION_CLOSED = "INVITATION_CLOSED";
    static final String KEY_CHANGED = "KEY_CHANGED";
    static final String NAME_REQUIRED = "NAME_REQUIRED";
    static final String PHONE_NOT_VERIFIED = "PHONE_NOT_VERIFIED";
    static final String KEY_MISMATCH = "KEY_MISMATCH";
    static final String NO_KEY = "NO_KEY";
    static final String KEY_NOT_LOST = "KEY_NOT_LOST";
    static final String KEY_CHECK_FAILED = "KEY_CHECK_FAILED";

    private TrustCodes() {
    }
}
