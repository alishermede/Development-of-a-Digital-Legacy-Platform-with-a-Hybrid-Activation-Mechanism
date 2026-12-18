package kz.dlp.shared.error;

/**
 * Codes that any operation can return (contract, "Conventions"). Codes of one operation, such as
 * {@code STALE_VERSION}, belong to the module that implements it.
 */
public final class ProblemCodes {

    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    public static final String NOT_ACCEPTABLE = "NOT_ACCEPTABLE";
    public static final String GONE = "GONE";
    public static final String TOO_LARGE = "TOO_LARGE";
    public static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";
    public static final String INVALID = "INVALID";
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String INTERNAL = "INTERNAL";
    /** Changes of capsules, persons or settings in CHECK_IN_PENDING, AWAITING_CONFIRMATION and WAITING_PERIOD. */
    public static final String ACTIVATION_IN_PROGRESS = "ACTIVATION_IN_PROGRESS";
    /** Changes after the release. */
    public static final String RELEASED = "RELEASED";
    /** 403 for a request with an owner session but without its CSRF token (contract, "Authentication"). */
    public static final String CSRF = "CSRF";

    private ProblemCodes() {
    }

    /** The generic code for an HTTP status. */
    public static String forStatus(int status) {
        return switch (status) {
            case 401 -> UNAUTHENTICATED;
            case 403 -> FORBIDDEN;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 410 -> GONE;
            case 413 -> TOO_LARGE;
            case 415 -> UNSUPPORTED_MEDIA_TYPE;
            case 400, 422 -> INVALID;
            case 429 -> RATE_LIMITED;
            default -> INTERNAL;
        };
    }
}
