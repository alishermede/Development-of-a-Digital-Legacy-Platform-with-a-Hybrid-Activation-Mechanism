package kz.dlp.auth;

import java.util.Locale;
import kz.dlp.shared.error.ApiException;

/**
 * The stored form of an email address (contract, "Conventions"): spaces around are removed and the domain is in lower
 * case; the part before {@code @} keeps its case. The schema has already checked the characters and the one {@code @}.
 */
final class EmailAddresses {

    private static final int MAX_LENGTH = 254;

    private EmailAddresses() {
    }

    static String normalize(String typed) {
        String email = typed.strip();
        int at = email.indexOf('@');
        if (at <= 0 || at != email.lastIndexOf('@') || at == email.length() - 1 || email.length() > MAX_LENGTH) {
            throw ApiException.invalid("Invalid value: email.");
        }
        return email.substring(0, at + 1) + email.substring(at + 1).toLowerCase(Locale.ROOT);
    }
}
