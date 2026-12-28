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
                String sms = ConfirmationTexts.of(language).message(state, false, "Айгерим", 4, 5, cabinet).sms();
                assertThat(sms.length()).as(sms).isLessThanOrEqualTo(134);
                assertThat(sms).startsWith("MURA: ").contains("4", "5").endsWith(cabinet)
                        .doesNotContain("Айгерим", "%");
            }
        }
    }

    @Test
    void onlyTheEmailNamesThePerson() {
        for (String language : List.of("ru", "kk")) {
            for (String state : List.of("CONFIRMED", "NOT_COUNTED", "WITHDRAWN")) {
                Release.OwnerMessage message = ConfirmationTexts.of(language).message(state, false, "Айгерим", 1, 2,
                        "https://x/");
                assertThat(message.email()).contains("«Айгерим»: ");
                assertThat(message.telegram()).doesNotContain("Айгерим")
                        .contains("kk".equals(language) ? "Сенімді адам: " : "Доверенное лицо: ");
                assertThat(message.subject()).doesNotContain("Айгерим");
            }
        }
    }

    @Test
    void aConfirmationThatDoesNotCountHasItsOwnSubjectAndSms() {
        Release.OwnerMessage russian = ConfirmationTexts.of("ru").message("NOT_COUNTED", false, null, 0, 2, "https://x/");
        assertThat(russian.subject()).isEqualTo("MURA: подтверждение не засчитано: 0 из 2");
        assertThat(russian.sms()).startsWith("MURA: есть подтверждение, но оно не засчитано: 0 из 2.");
        Release.OwnerMessage kazakh = ConfirmationTexts.of("kk").message("NOT_COUNTED", false, null, 0, 2, "https://x/");
        assertThat(kazakh.subject()).isEqualTo("MURA: растау есепке алынбады: 0 / 2");
        assertThat(kazakh.sms()).startsWith("MURA: растау келді, бірақ есепке алынбады: 0 / 2.");
    }

    @Test
    void aPersonWithoutANameIsATrustedPerson() {
        assertThat(ConfirmationTexts.of("ru").message("CONFIRMED", false, null, 1, 2, "https://x/").email())
                .contains("Доверенное лицо: получено подтверждение");
    }

    @Test
    void theEmailNamesWhatStartedTheConfirmations() {
        assertThat(ConfirmationTexts.of("ru").message("CONFIRMED", false, null, 1, 2, "https://x/").email())
                .contains("Вы не ответили на проверки связи").doesNotContain("%");
        assertThat(ConfirmationTexts.of("ru").message("CONFIRMED", true, null, 1, 2, "https://x/").email())
                .contains("сообщило одно из ваших доверенных лиц").doesNotContain("Вы не ответили", "%");
        assertThat(ConfirmationTexts.of("kk").message("CONFIRMED", true, null, 1, 2, "https://x/").email())
                .contains("сенімді адамдарыңыздың бірі хабарлады").doesNotContain("%");
    }

    @Test
    void theMessagesAboutAReportAreCompleteAndShortBySms() {
        String cabinet = "https://" + "s".repeat(36) + "/";
        for (String language : List.of("ru", "kk")) {
            for (Release.OwnerMessage message : List.of(ConfirmationTexts.of(language).reported(2, cabinet),
                    ConfirmationTexts.of(language).reportEnded(cabinet))) {
                assertThat(message.sms().length()).as(message.sms()).isLessThanOrEqualTo(134);
                assertThat(message.sms()).startsWith("MURA: ").endsWith(cabinet).doesNotContain("%");
                assertThat(message.email()).contains(cabinet).doesNotContain("%");
            }
        }
    }
}
