package kz.dlp.capsules;

/** Problem codes of the capsule operations (contract v0.5.0). */
final class CapsuleCodes {

    static final String CAPSULE_EXISTS = "CAPSULE_EXISTS";
    static final String LIMIT_REACHED = "LIMIT_REACHED";
    static final String STALE_VERSION = "STALE_VERSION";
    static final String UPLOAD_PENDING = "UPLOAD_PENDING";
    static final String STALE_UPLOAD = "STALE_UPLOAD";
    static final String KEY_NOT_VERIFIED = "KEY_NOT_VERIFIED";
    static final String SHARES_MISMATCH = "SHARES_MISMATCH";

    private CapsuleCodes() {
    }
}
