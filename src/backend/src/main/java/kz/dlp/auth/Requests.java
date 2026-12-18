package kz.dlp.auth;

import java.time.ZoneId;
import java.util.UUID;
import kz.dlp.shared.error.ApiException;
import org.jspecify.annotations.Nullable;

/**
 * Checks of request values that the schema cannot express. A failure is 422 {@code INVALID} with the field name, never
 * the value (contract, "Conventions").
 */
final class Requests {

    /** Ciphertexts of keys are short; this bound only stops a client from storing large values in key fields. */
    static final int MAX_WRAPPED_KEY_BYTES = 1024;

    private Requests() {
    }

    static byte[] key(byte[] value, String field) {
        if (value.length != AuthKeyHasher.KEY_BYTES) {
            throw ApiException.invalid("Invalid value: " + field + ".");
        }
        return value;
    }

    static byte[] wrappedKey(byte[] value, String field) {
        if (value.length == 0 || value.length > MAX_WRAPPED_KEY_BYTES) {
            throw ApiException.invalid("Invalid value: " + field + ".");
        }
        return value;
    }

    /** The browser generates owner IDs as random (version 4) UUIDs. */
    static UUID ownerId(UUID value) {
        if (value.version() != 4 || value.variant() != 2) {
            throw ApiException.invalid("Invalid value: ownerId.");
        }
        return value;
    }

    /** An IANA zone such as {@code Asia/Almaty}, or nothing. */
    static @Nullable String timeZone(@Nullable String value) {
        if (value != null && !ZoneId.getAvailableZoneIds().contains(value)) {
            throw ApiException.invalid("Invalid value: timeZone.");
        }
        return value;
    }
}
