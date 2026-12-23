package kz.dlp.activation;

import org.jspecify.annotations.Nullable;

/**
 * The owner's messages about a confirmation or its withdrawal (FR-NOT-05), in Russian and Kazakh: who it was, how many
 * confirmations count and are needed, and how to stop the process. The email and the Telegram message name the person,
 * as the history in the cabinet does; the SMS names nobody and fits in two segments (NFR-L10N-03). Never a capsule
 * title or content (FR-NOT-07). The Kazakh texts still need a fluent reader.
 */
enum ConfirmationTexts {

    RU("Доверенное лицо",
            "MURA: доверенное лицо подтвердило событие: %1$d из %2$d",
            """
                    Здравствуйте!

                    %1$s: получено подтверждение, что с вами что-то случилось. Вы не ответили на проверки связи, \
                    поэтому мы спросили доверенных лиц.

                    %2$sСейчас подтверждений: %3$d из %4$d. Когда их станет %4$d, начнётся период ожидания, а после \
                    него капсулы будут переданы получателям.

                    Если с вами всё хорошо, отмените процесс в кабинете с мастер-паролем:

                    %5$s

                    MURA
                    """,
            "Это подтверждение не засчитано: у этого человека нет частей ключа от всех капсул. ",
            "MURA: подтвердили %1$d из %2$d, что с вами что-то случилось. Если всё хорошо, отмените: %3$s",
            "MURA: подтверждение отозвано: %1$d из %2$d",
            """
                    Здравствуйте!

                    %1$s: подтверждение отозвано. Сейчас подтверждений: %3$d из %4$d.

                    Процесс продолжается: доверенные лица ещё могут подтвердить событие. Если с вами всё хорошо, \
                    отмените процесс в кабинете с мастер-паролем:

                    %5$s

                    MURA
                    """,
            "MURA: подтверждение отозвано, осталось %1$d из %2$d. Если всё хорошо, отмените: %3$s"),
    KK("Сенімді адам",
            "MURA: сенімді адам оқиғаны растады: %1$d / %2$d",
            """
                    Сәлеметсіз бе!

                    %1$s: сізге бір нәрсе болғанын растау келді. Сіз байланыс тексерулеріне жауап бермедіңіз, \
                    сондықтан біз сенімді адамдардан сұрадық.

                    %2$sҚазір растаулар саны: %3$d / %4$d. Олар %4$d болғанда күту кезеңі басталады, одан кейін \
                    капсулалар алушыларға беріледі.

                    Егер сізде бәрі жақсы болса, кабинетте мастер-құпиясөзбен процесті тоқтатыңыз:

                    %5$s

                    MURA
                    """,
            "Бұл растау есепке алынбады: бұл адамда барлық капсула кілттерінің бөліктері жоқ. ",
            "MURA: сізге бір нәрсе болғаны расталды: %1$d / %2$d. Бәрі жақсы болса, тоқтатыңыз: %3$s",
            "MURA: растау қайтарып алынды: %1$d / %2$d",
            """
                    Сәлеметсіз бе!

                    %1$s: растау қайтарып алынды. Қазір растаулар саны: %3$d / %4$d.

                    Процесс жалғасуда: сенімді адамдар оқиғаны әлі растай алады. Егер сізде бәрі жақсы болса, \
                    кабинетте мастер-құпиясөзбен процесті тоқтатыңыз:

                    %5$s

                    MURA
                    """,
            "MURA: растау қайтарып алынды, қалды: %1$d / %2$d. Бәрі жақсы болса, тоқтатыңыз: %3$s");

    /** One message for the three kinds of channel; email and Telegram share the text. */
    record Message(String subject, String text, String sms) {
    }

    private final String somebody;
    private final String confirmedSubject;
    private final String confirmed;
    private final String notCounted;
    private final String confirmedSms;
    private final String withdrawnSubject;
    private final String withdrawn;
    private final String withdrawnSms;

    ConfirmationTexts(String somebody, String confirmedSubject, String confirmed, String notCounted,
            String confirmedSms, String withdrawnSubject, String withdrawn, String withdrawnSms) {
        this.somebody = somebody;
        this.confirmedSubject = confirmedSubject;
        this.confirmed = confirmed;
        this.notCounted = notCounted;
        this.confirmedSms = confirmedSms;
        this.withdrawnSubject = withdrawnSubject;
        this.withdrawn = withdrawn;
        this.withdrawnSms = withdrawnSms;
    }

    /** {@code state} is a value of {@code confirmation_notice.told}. */
    Message message(String state, @Nullable String person, int count, int needed, String cabinet) {
        String name = person == null ? somebody : "«" + person + "»";
        if ("WITHDRAWN".equals(state)) {
            return new Message(withdrawnSubject.formatted(count, needed),
                    withdrawn.formatted(name, "", count, needed, cabinet),
                    withdrawnSms.formatted(count, needed, cabinet));
        }
        return new Message(confirmedSubject.formatted(count, needed),
                confirmed.formatted(name, "NOT_COUNTED".equals(state) ? notCounted : "", count, needed, cabinet),
                confirmedSms.formatted(count, needed, cabinet));
    }

    static ConfirmationTexts of(String language) {
        return "kk".equals(language) ? KK : RU;
    }
}
