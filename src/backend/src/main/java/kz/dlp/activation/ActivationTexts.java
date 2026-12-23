package kz.dlp.activation;

/**
 * Texts of the activation for the owner, in Russian and Kazakh: the check-ins (FR-NOT-02) and the notice that the
 * process stopped. Plain text; no capsule title or content (FR-NOT-07). The wording follows the DIP-46 copy review;
 * the Kazakh texts still need a fluent reader on the stand.
 */
enum ActivationTexts {

    RU("MURA: вы на связи? Подтвердите, что всё хорошо.",
            "MURA: напоминаем о проверке. Ответ пока не получен.",
            "MURA: последняя проверка. Если ответа не будет, мы запросим подтверждения у доверенных лиц.",
            "Со мной всё хорошо",
            " Ответить: %s",
            "MURA: проверки остановлены",
            """
                    Здравствуйте!

                    Проверки связи остановлены: доверенных лиц, которые могут дать подтверждение, стало меньше, чем \
                    нужно. Пока это так, процесс не запустится, даже если вы перестанете отвечать.

                    Откройте кабинет:

                    %s

                    Он покажет, что нужно сделать: сверить коды безопасности или сначала пригласить доверенное лицо. \
                    Затем кабинет сам обновит ключи капсул и снова включит проверки. Если они не включились, \
                    запустите их в разделе «Передача».

                    MURA
                    """),
    KK("MURA: байланыстасыз ба? Бәрі жақсы екенін растаңыз.",
            "MURA: тексеру туралы еске саламыз. Әзірге жауап алынған жоқ.",
            "MURA: соңғы тексеру. Жауап болмаса, сенімді адамдардан растау сұраймыз.",
            "Менде бәрі жақсы",
            " Жауап беру: %s",
            "MURA: тексерулер тоқтатылды",
            """
                    Сәлеметсіз бе!

                    Байланыс тексерулері тоқтатылды: растау бере алатын сенімді адамдар қажетті саннан аз болып \
                    қалды. Осылай тұрғанда, сіз жауап беруді тоқтатсаңыз да, процесс басталмайды.

                    Кабинетті ашыңыз:

                    %s

                    Ол не істеу керегін көрсетеді: қауіпсіздік кодтарын салыстыру немесе алдымен сенімді адамды \
                    шақыру. Содан кейін кабинет капсулалардың кілттерін өзі жаңартып, тексерулерді қайта қосады. \
                    Егер олар қосылмаса, «Передача» бөлімінде іске қосыңыз.

                    MURA
                    """);

    final String scheduled;
    final String repeated;
    final String finalCheckIn;
    final String button;
    final String smsLink;
    final String stoppedSubject;
    final String stopped;

    ActivationTexts(String scheduled, String repeated, String finalCheckIn, String button, String smsLink,
            String stoppedSubject, String stopped) {
        this.scheduled = scheduled;
        this.repeated = repeated;
        this.finalCheckIn = finalCheckIn;
        this.button = button;
        this.smsLink = smsLink;
        this.stoppedSubject = stoppedSubject;
        this.stopped = stopped;
    }

    static ActivationTexts of(String language) {
        return "kk".equals(language) ? KK : RU;
    }

    /** The question of a check-in step. */
    String checkIn(String stage) {
        return switch (stage) {
            case "SCHEDULED" -> scheduled;
            case "REPEATED" -> repeated;
            default -> finalCheckIn;
        };
    }
}
