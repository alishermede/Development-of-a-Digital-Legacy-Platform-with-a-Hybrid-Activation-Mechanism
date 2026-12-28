package kz.dlp.activation;

/**
 * Texts of the second half of the process, in Russian and Kazakh: the request to trusted persons (FR-NOT-04), the
 * notice of a cancellation to them, the waiting-period notice to the owner (FR-ACT-09) and the notice to recipients
 * (FR-NOT-06). Plain text with the owner's name only; never a capsule title or content (FR-NOT-07). The wording
 * follows the DIP-46 copy review; the Kazakh texts still need a fluent reader on the stand.
 */
enum ReleaseTexts {

    RU("MURA: %s не отвечает на проверки связи. Подтвердите в приложении, только если знаете, что случилось "
                    + "что-то серьёзное. Если не уверены, не подтверждайте и свяжитесь с этим человеком.",
            "MURA: доверенное лицо сообщило, что с человеком по имени %s что-то случилось. Подтвердите в приложении, "
                    + "только если знаете об этом. Если не уверены, не подтверждайте и свяжитесь с этим человеком.",
            "Открыть MURA",
            " Откройте бота: %s",
            "MURA: %s отменяет процесс, подтверждение больше не нужно.",
            "MURA: начался период ожидания",
            """
                    Здравствуйте!

                    Доверенные лица подтвердили, что с вами что-то случилось. Если это ошибка, отмените процесс в \
                    кабинете с мастер-паролем до %s. После этого капсулы будут переданы получателям, каждая — после \
                    своей задержки.

                    %s

                    MURA
                    """,
            "MURA: вам доступна капсула. Её оставил человек по имени %s. Откройте приложение, чтобы её увидеть."),
    KK("MURA: %s байланыс тексерулеріне жауап бермеді. Маңызды бір нәрсе болғанын білсеңіз ғана, қосымшада "
                    + "растаңыз. Сенімді болмасаңыз, растамаңыз және осы адаммен байланысыңыз.",
            "MURA: сенімді адам %s деген кісіге бір нәрсе болғанын хабарлады. Бұл туралы білсеңіз ғана, қосымшада "
                    + "растаңыз. Сенімді болмасаңыз, растамаңыз және осы адаммен байланысыңыз.",
            "MURA ашу",
            " Ботты ашыңыз: %s",
            "MURA: %s процесті тоқтатты, растау енді қажет емес.",
            "MURA: күту кезеңі басталды",
            """
                    Сәлеметсіз бе!

                    Сенімді адамдар сізге бір нәрсе болғанын растады. Егер бұл қате болса, %s дейін кабинетте \
                    мастер-құпиясөзбен процесті тоқтатыңыз. Одан кейін капсулалар алушыларға әрқайсысы өз кідірісінен \
                    кейін беріледі.

                    %s

                    MURA
                    """,
            "MURA: %s сізге капсула қалдырды. Көру үшін қосымшаны ашыңыз.");

    final String askTrusted;
    final String askReported;
    final String openButton;
    final String smsBot;
    final String cancelled;
    final String waitingSubject;
    final String waiting;
    final String capsuleAvailable;

    ReleaseTexts(String askTrusted, String askReported, String openButton, String smsBot, String cancelled,
            String waitingSubject, String waiting, String capsuleAvailable) {
        this.askTrusted = askTrusted;
        this.askReported = askReported;
        this.openButton = openButton;
        this.smsBot = smsBot;
        this.cancelled = cancelled;
        this.waitingSubject = waitingSubject;
        this.waiting = waiting;
        this.capsuleAvailable = capsuleAvailable;
    }

    static ReleaseTexts of(String language) {
        return "kk".equals(language) ? KK : RU;
    }
}
