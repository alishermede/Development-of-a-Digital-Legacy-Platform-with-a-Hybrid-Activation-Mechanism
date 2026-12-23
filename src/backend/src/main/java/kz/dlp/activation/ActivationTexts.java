package kz.dlp.activation;

/**
 * Texts of the activation for the owner, in Russian and Kazakh: the check-ins (FR-NOT-02) and the notice that the
 * process stopped. Plain text; no capsule title or content (FR-NOT-07). The templates of DIP-46 will replace them,
 * and the Kazakh ones still need a native speaker's reading.
 */
enum ActivationTexts {

    RU("MURA: вы в порядке? Это плановая проверка.",
            "MURA: напоминание — вы в порядке? Ответа на проверку пока нет.",
            "MURA: последняя проверка. Если вы не ответите, ваших доверенных лиц попросят подтвердить, что с вами "
                    + "что-то случилось.",
            "Я в порядке",
            " Ответить: %s",
            "MURA: проверки остановлены",
            """
                    Здравствуйте!

                    Проверки «Я в порядке» остановлены: доверенных лиц с подтверждённым ключом стало меньше, чем нужно \
                    подтверждений (k). Пока это так, процесс не запустится, даже если вы перестанете отвечать.

                    Проверьте доверенных лиц и сверку ключей в кабинете и запустите проверки снова:

                    %s

                    MURA
                    """),
    KK("MURA: сіз амансыз ба? Бұл жоспарлы тексеру.",
            "MURA: еске салу — сіз амансыз ба? Тексеруге әлі жауап жоқ.",
            "MURA: соңғы тексеру. Жауап бермесеңіз, сенімді адамдарыңыздан сізге бір нәрсе болғанын растауды "
                    + "сұраймыз.",
            "Мен аманмын",
            " Жауап беру: %s",
            "MURA: тексерулер тоқтатылды",
            """
                    Сәлеметсіз бе!

                    «Мен аманмын» тексерулері тоқтатылды: кілті расталған сенімді адамдар қажетті растаулар санынан \
                    (k) аз болып қалды. Осылай тұрғанда, сіз жауап беруді тоқтатсаңыз да, процесс басталмайды.

                    Кабинетте сенімді адамдарды және кілттерді салыстыруды тексеріп, тексерулерді қайта іске қосыңыз:

                    %s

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
