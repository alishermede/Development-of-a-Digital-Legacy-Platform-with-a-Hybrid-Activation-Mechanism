package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ConfirmationTextsTests {

    /** NFR-L10N-03: two segments of 67 characters, with an address of 45 characters. */
    @Test
    void anSmsFitsInTwoSegmentsAndNamesNobody() {
        String cabinet = "https://" + "s".repeat(36) + "/";
        for (String language : List.of("ru", "kk")) {
            for (String state : List.of("CONFIRMED", "NOT_COUNTED", "WITHDRAWN")) {
                String sms = ConfirmationTexts.of(language).message(state, "Айгерим", 4, 5, cabinet).sms();
                assertThat(sms.length()).as(sms).isLessThanOrEqualTo(134);
                assertThat(sms).startsWith("MURA: ").contains("4", "5").endsWith(cabinet)
                        .doesNotContain("Айгерим", "%");
            }
        }
    }

    @Test
    void aPersonWithoutANameIsATrustedPerson() {
        assertThat(ConfirmationTexts.of("ru").message("CONFIRMED", null, 1, 2, "https://x/").text())
                .contains("Доверенное лицо: получено подтверждение");
    }
}
