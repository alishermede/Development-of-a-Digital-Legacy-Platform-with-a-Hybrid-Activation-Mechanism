package kz.dlp;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Mini App {@code initData} signed like Telegram signs it ("Validating data received via the Mini App"), with the
 * test bot token of the build. The fields include {@code signature} (Telegram's Ed25519 signature for third parties),
 * which is part of the data-check-string for the bot token check, as Telegram sends it.
 */
public final class TestInitData {

    /** The bot token of the tests, from the surefire settings in pom.xml. */
    public static final String BOT_TOKEN = "123456:test-only-bot-token";

    private TestInitData() {
    }

    /** initData of this Telegram user, received by the Mini App at {@code authDate}. */
    public static String of(long telegramUserId, Instant authDate) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("query_id", "AAH-test-query");
        fields.put("user", "{\"id\":" + telegramUserId + ",\"first_name\":\"Test\",\"language_code\":\"ru\"}");
        fields.put("auth_date", Long.toString(authDate.getEpochSecond()));
        fields.put("signature", "dGVzdC1zaWduYXR1cmUtb2YtdGVsZWdyYW0");
        return signed(fields, BOT_TOKEN);
    }

    /** Fields signed with a bot token: the hash is added as the last field. */
    public static String signed(Map<String, String> fields, String botToken) {
        String dataCheckString = new TreeMap<>(fields).entrySet().stream()
                .map(field -> field.getKey() + "=" + field.getValue()).collect(Collectors.joining("\n"));
        byte[] secret = hmac("WebAppData".getBytes(StandardCharsets.UTF_8), botToken.getBytes(StandardCharsets.UTF_8));
        String hash = HexFormat.of().formatHex(hmac(secret, dataCheckString.getBytes(StandardCharsets.UTF_8)));
        return fields.entrySet().stream().map(field -> encode(field.getKey()) + "=" + encode(field.getValue()))
                .collect(Collectors.joining("&")) + "&hash=" + hash;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
