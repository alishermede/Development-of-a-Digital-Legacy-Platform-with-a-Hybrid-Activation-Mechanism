package kz.dlp.shared.text;

/**
 * Names that the server sends to other people in Telegram or SMS messages (the owner's name and a person's name) may
 * not contain control characters (Unicode category Cc, U+0000 to U+001F and U+007F to U+009F) or the bidirectional
 * controls U+202A to U+202E and U+2066 to U+2069 (contract, "Conventions"). Otherwise a name could break the lines of
 * a message or change the direction of the text around it. The contract states the same rule as the {@code pattern}
 * of the name schemas.
 */
public final class Names {

    private Names() {
    }

    /** Whether the name, as submitted (before spaces around it are removed), holds a character of the rule. */
    public static boolean hasControlCharacters(String name) {
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.getType(c) == Character.CONTROL || (c >= '\u202A' && c <= '\u202E')
                    || (c >= '\u2066' && c <= '\u2069')) {
                return true;
            }
        }
        return false;
    }
}
