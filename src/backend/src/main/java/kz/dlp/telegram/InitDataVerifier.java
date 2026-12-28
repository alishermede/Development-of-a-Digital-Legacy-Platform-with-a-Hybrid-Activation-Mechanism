package kz.dlp.telegram;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks the {@code initData} of the Mini App (NFR-SEC-09), as Telegram describes it in "Validating data received via
 * the Mini App": the data-check-string is every received field except {@code hash}, sorted by name, as
 * {@code name=value} lines joined by a line feed. Its HMAC-SHA-256 with the key HMAC-SHA-256("WebAppData", bot token)
 * must equal {@code hash}; the comparison takes the same time for any difference. {@code auth_date} may be at most
 * 1 hour old by the real clock. {@code initDataUnsafe} of the client is never used: only these checked values are.
 */
@Component
class InitDataVerifier {

    static final Duration MAX_AGE = Duration.ofHours(1);
    /** A phone's clock may be a little ahead of the server's. */
    static final Duration MAX_SKEW = Duration.ofMinutes(1);
    /** Real initData is well under 2 KB; a longer value is refused before any work. */
    static final int MAX_LENGTH = 4096;

    /** A Telegram user proven by initData. */
    record TelegramUser(long id, @Nullable String languageCode) {
    }

    private final byte @Nullable [] secretKey;
    private final JsonMapper json = JsonMapper.builder().build();

    InitDataVerifier(@Value("${dl.telegram.bot-token:}") String botToken) {
        this.secretKey = !BotTokens.usable(botToken) ? null : hmac("WebAppData".getBytes(StandardCharsets.UTF_8),
                botToken.getBytes(StandardCharsets.UTF_8));
    }

    /** The user of valid initData, or empty for anything else; never says why, so a client cannot probe. */
    Optional<TelegramUser> verify(@Nullable String initData, Instant now) {
        if (secretKey == null || initData == null || initData.isEmpty() || initData.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        Map<String, String> fields = parse(initData);
        if (fields == null) {
            return Optional.empty();
        }
        String hash = fields.remove("hash");
        byte[] expected = hex(hash);
        if (expected == null) {
            return Optional.empty();
        }
        String dataCheckString = fields.entrySet().stream().map(field -> field.getKey() + "=" + field.getValue())
                .collect(Collectors.joining("\n"));
        if (!MessageDigest.isEqual(expected, hmac(secretKey, dataCheckString.getBytes(StandardCharsets.UTF_8)))) {
            return Optional.empty();
        }
        Instant authDate = epochSeconds(fields.get("auth_date"));
        if (authDate == null || authDate.isBefore(now.minus(MAX_AGE)) || authDate.isAfter(now.plus(MAX_SKEW))) {
            return Optional.empty();
        }
        return user(fields.get("user"));
    }

    /** Fields sorted by name, or null for a malformed string or a repeated name. */
    private static @Nullable TreeMap<String, String> parse(String initData) {
        TreeMap<String, String> fields = new TreeMap<>();
        for (String pair : initData.split("&", -1)) {
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                return null;
            }
            try {
                String name = URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
                if (fields.put(name, value) != null) {
                    return null;
                }
            } catch (IllegalArgumentException malformed) {
                return null;
            }
        }
        return fields;
    }

    private Optional<TelegramUser> user(@Nullable String user) {
        if (user == null) {
            return Optional.empty();
        }
        try {
            JsonNode node = json.readTree(user);
            JsonNode id = node.path("id");
            if (!id.isIntegralNumber() || id.asLong() <= 0) {
                return Optional.empty();
            }
            JsonNode language = node.path("language_code");
            return Optional.of(new TelegramUser(id.asLong(), language.isString() ? language.asString() : null));
        } catch (JacksonException malformed) {
            return Optional.empty();
        }
    }

    private static @Nullable Instant epochSeconds(@Nullable String value) {
        if (value == null || !value.matches("[0-9]{1,12}")) {
            return null;
        }
        return Instant.ofEpochSecond(Long.parseLong(value));
    }

    private static byte @Nullable [] hex(@Nullable String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            return null;
        }
        return HexFormat.of().parseHex(value);
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 is part of every JDK", e);
        }
    }
}
