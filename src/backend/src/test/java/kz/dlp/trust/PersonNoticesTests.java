package kz.dlp.trust;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PersonNoticesTests {

    /** NFR-L10N-03: two segments of 67 characters, with an address of 45 characters. */
    @Test
    void anSmsAboutARefusalOrAFailedKeyCheckFitsInTwoSegments() {
        String cabinet = "https://" + "s".repeat(36) + "/";
        for (String text : List.of(PersonNotices.CHECK_FAILED_SMS_RU, PersonNotices.CHECK_FAILED_SMS_KK,
                PersonNotices.DECLINED_SMS_RU, PersonNotices.DECLINED_SMS_KK)) {
            String sms = text.formatted(cabinet);
            assertThat(sms.length()).as(sms).isLessThanOrEqualTo(134);
            assertThat(sms).startsWith("MURA: ").endsWith(cabinet);
        }
    }
}
