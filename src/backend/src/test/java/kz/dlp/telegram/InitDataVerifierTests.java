package kz.dlp.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import kz.dlp.TestInitData;
import org.junit.jupiter.api.Test;

/** The check of Mini App initData (NFR-SEC-09) without the application. */
class InitDataVerifierTests {

    static final Instant NOW = Instant.parse("2026-12-24T09:00:00Z");

    final InitDataVerifier verifier = new InitDataVerifier(TestInitData.BOT_TOKEN);

    @Test
    void signedInitDataGivesTheUserAndTheLanguage() {
        InitDataVerifier.TelegramUser user = verifier.verify(TestInitData.of(777, NOW), NOW).orElseThrow();
        assertThat(user.id()).isEqualTo(777);
        assertThat(user.languageCode()).isEqualTo("ru");
    }

    @Test
    void anyChangedFieldOrAnotherBotTokenIsRefused() {
        String valid = TestInitData.of(777, NOW);
        assertThat(verifier.verify(valid.replace("%22id%22%3A777", "%22id%22%3A778"), NOW)).as("another user").isEmpty();
        assertThat(verifier.verify(valid.replace("query_id=AAH", "query_id=AAX"), NOW)).as("another field").isEmpty();
        assertThat(verifier.verify(valid.replaceAll("signature=[^&]*&", ""), NOW))
                .as("signature is part of the checked data").isEmpty();
        assertThat(new InitDataVerifier("654321:another-bot").verify(valid, NOW)).as("another bot").isEmpty();
        assertThat(new InitDataVerifier("").verify(valid, NOW)).as("no bot token").isEmpty();
    }

    @Test
    void malformedInitDataIsRefused() {
        String valid = TestInitData.of(777, NOW);
        String hash = valid.substring(valid.indexOf("&hash=") + 6);
        assertThat(verifier.verify(null, NOW)).isEmpty();
        assertThat(verifier.verify("", NOW)).isEmpty();
        assertThat(verifier.verify(valid.substring(0, valid.indexOf("&hash=")), NOW)).as("no hash").isEmpty();
        assertThat(verifier.verify(valid.replace(hash, hash.toUpperCase()), NOW)).as("hash in capitals").isEmpty();
        assertThat(verifier.verify(valid + "&hash=" + hash, NOW)).as("a repeated field").isEmpty();
        assertThat(verifier.verify(valid + "&broken", NOW)).as("a field without a value").isEmpty();
        assertThat(verifier.verify("a=" + "b".repeat(InitDataVerifier.MAX_LENGTH), NOW)).as("too long").isEmpty();
    }

    @Test
    void initDataIsValidForOneHourOfTheRealClock() {
        assertThat(verifier.verify(TestInitData.of(777, NOW.minus(Duration.ofMinutes(59))), NOW)).isPresent();
        assertThat(verifier.verify(TestInitData.of(777, NOW.minus(Duration.ofHours(1))), NOW)).isPresent();
        assertThat(verifier.verify(TestInitData.of(777, NOW.minus(Duration.ofHours(1)).minusSeconds(1)), NOW))
                .isEmpty();
        assertThat(verifier.verify(TestInitData.of(777, NOW.plusSeconds(60)), NOW)).as("a phone a little ahead")
                .isPresent();
        assertThat(verifier.verify(TestInitData.of(777, NOW.plusSeconds(61)), NOW)).isEmpty();
    }

    @Test
    void theUserMustHaveANumericId() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("auth_date", Long.toString(NOW.getEpochSecond()));
        assertThat(verifier.verify(TestInitData.signed(fields, TestInitData.BOT_TOKEN), NOW)).as("no user").isEmpty();
        fields.put("user", "{\"id\":\"777\"}");
        assertThat(verifier.verify(TestInitData.signed(fields, TestInitData.BOT_TOKEN), NOW)).isEmpty();
        fields.put("user", "{\"id\":-1}");
        assertThat(verifier.verify(TestInitData.signed(fields, TestInitData.BOT_TOKEN), NOW)).isEmpty();
        fields.put("user", "not json");
        assertThat(verifier.verify(TestInitData.signed(fields, TestInitData.BOT_TOKEN), NOW)).isEmpty();
        fields.put("user", "{\"id\":777}");
        assertThat(verifier.verify(TestInitData.signed(fields, TestInitData.BOT_TOKEN), NOW)).isPresent();
    }
}
