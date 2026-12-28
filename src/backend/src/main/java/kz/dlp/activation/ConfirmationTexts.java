package kz.dlp.activation;

import org.jspecify.annotations.Nullable;

/**
 * The owner's messages about a confirmation or its withdrawal (FR-NOT-05), in Russian and Kazakh: who it was, how many
 * confirmations count and are needed, and how to stop the process. Only the email names the person, as the history in
 * the cabinet does. The Telegram message and the SMS name nobody, because someone else may hold the owner's phone; the
 * SMS fits in two segments (NFR-L10N-03). Never a capsule
 * title or content (FR-NOT-07). The Kazakh texts still need a fluent reader.
 */
enum ConfirmationTexts {

    RU("Доверенное лицо",
            "MURA: доверенное лицо подтвердило событие: %1$d из %2$d",
            """
                    Здравствуйте!

                    %1$s: получено подтверждение, что с вами что-то случилось. %6$s

                    %2$sСейчас подтверждений: %3$d из %4$d. Когда их станет %4$d, начнётся период ожидания, а после \
                    него капсулы будут переданы получателям, каждая — после своей задержки.

                    Если с вами всё хорошо, отмените процесс в кабинете с мастер-паролем:

                    %5$s

                    MURA
                    """,
            "Это подтверждение не засчитано: у этого человека нет частей ключа от всех капсул. ",
            "MURA: подтверждение не засчитано: %1$d из %2$d",
            "MURA: есть подтверждение, но оно не засчитано: %1$d из %2$d. Если всё хорошо, отмените: %3$s",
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
            "MURA: подтверждение отозвано, осталось %1$d из %2$d. Если всё хорошо, отмените: %3$s",
            "Вы не ответили на проверки связи, поэтому мы спросили доверенных лиц.",
            "Об этом сообщило одно из ваших доверенных лиц, поэтому мы спросили и остальных.",
            "MURA: доверенное лицо сообщило, что с вами что-то случилось",
            """
                    Здравствуйте!

                    Одно из ваших доверенных лиц сообщило, что с вами что-то случилось. Мы попросили доверенных лиц \
                    подтвердить это. Нужно подтверждений: %1$d. Когда их станет столько, начнётся период ожидания, а \
                    после него капсулы будут переданы получателям, каждая — после своей задержки.

                    Если с вами всё хорошо, отмените процесс в кабинете с мастер-паролем:

                    %2$s

                    MURA
                    """,
            "MURA: сообщили, что с вами что-то случилось. Если всё хорошо, отмените: %1$s",
            "MURA: сообщение никто не подтвердил",
            """
                    Здравствуйте!

                    Доверенное лицо сообщало, что с вами что-то случилось, но никто этого не подтвердил. Процесс \
                    остановлен, проверки связи продолжаются как раньше.

                    %1$s

                    MURA
                    """,
            "MURA: сообщение никто не подтвердил, проверки продолжаются. %1$s"),
    KK("Сенімді адам",
            "MURA: сенімді адам оқиғаны растады: %1$d / %2$d",
            """
                    Сәлеметсіз бе!

                    %1$s: сізге бір нәрсе болғанын растау келді. %6$s

                    %2$sҚазір растаулар саны: %3$d / %4$d. Олар %4$d болғанда күту кезеңі басталады, одан кейін \
                    капсулалар алушыларға әрқайсысы өз кідірісінен кейін беріледі.

                    Егер сізде бәрі жақсы болса, кабинетте мастер-құпиясөзбен процесті тоқтатыңыз:

                    %5$s

                    MURA
                    """,
            "Бұл растау есепке алынбады: бұл адамда барлық капсула кілттерінің бөліктері жоқ. ",
            "MURA: растау есепке алынбады: %1$d / %2$d",
            "MURA: растау келді, бірақ есепке алынбады: %1$d / %2$d. Бәрі жақсы болса, тоқтатыңыз: %3$s",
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
            "MURA: растау қайтарып алынды, қалды: %1$d / %2$d. Бәрі жақсы болса, тоқтатыңыз: %3$s",
            "Сіз байланыс тексерулеріне жауап бермедіңіз, сондықтан біз сенімді адамдардан сұрадық.",
            "Бұл туралы сенімді адамдарыңыздың бірі хабарлады, сондықтан біз қалғандарынан да сұрадық.",
            "MURA: сенімді адам сізге бір нәрсе болғанын хабарлады",
            """
                    Сәлеметсіз бе!

                    Сенімді адамдарыңыздың бірі сізге бір нәрсе болғанын хабарлады. Біз сенімді адамдардан мұны \
                    растауды сұрадық. Қажетті растаулар саны: %1$d. Олар жиналғанда күту кезеңі басталады, одан кейін \
                    капсулалар алушыларға әрқайсысы өз кідірісінен кейін беріледі.

                    Егер сізде бәрі жақсы болса, кабинетте мастер-құпиясөзбен процесті тоқтатыңыз:

                    %2$s

                    MURA
                    """,
            "MURA: сізге бір нәрсе болғаны хабарланды. Бәрі жақсы болса, тоқтатыңыз: %1$s",
            "MURA: хабарды ешкім растамады",
            """
                    Сәлеметсіз бе!

                    Сенімді адам сізге бір нәрсе болғанын хабарлаған еді, бірақ мұны ешкім растамады. Процесс \
                    тоқтатылды, байланыс тексерулері бұрынғыдай жалғасады.

                    %1$s

                    MURA
                    """,
            "MURA: хабарды ешкім растамады, тексерулер жалғасады. %1$s");

    private final String somebody;
    private final String confirmedSubject;
    private final String confirmed;
    private final String notCounted;
    private final String notCountedSubject;
    private final String notCountedSms;
    private final String confirmedSms;
    private final String withdrawnSubject;
    private final String withdrawn;
    private final String withdrawnSms;
    private final String afterSilence;
    private final String afterReport;
    private final String reportedSubject;
    private final String reportedText;
    private final String reportedSms;
    private final String endedSubject;
    private final String endedText;
    private final String endedSms;

    ConfirmationTexts(String somebody, String confirmedSubject, String confirmed, String notCounted,
            String notCountedSubject, String notCountedSms, String confirmedSms, String withdrawnSubject,
            String withdrawn, String withdrawnSms, String afterSilence, String afterReport, String reportedSubject,
            String reportedText, String reportedSms, String endedSubject, String endedText, String endedSms) {
        this.somebody = somebody;
        this.confirmedSubject = confirmedSubject;
        this.confirmed = confirmed;
        this.notCounted = notCounted;
        this.notCountedSubject = notCountedSubject;
        this.notCountedSms = notCountedSms;
        this.confirmedSms = confirmedSms;
        this.withdrawnSubject = withdrawnSubject;
        this.withdrawn = withdrawn;
        this.withdrawnSms = withdrawnSms;
        this.afterSilence = afterSilence;
        this.afterReport = afterReport;
        this.reportedSubject = reportedSubject;
        this.reportedText = reportedText;
        this.reportedSms = reportedSms;
        this.endedSubject = endedSubject;
        this.endedText = endedText;
        this.endedSms = endedSms;
    }

    /** A trusted person reported the event (FR-ACT-17). It names nobody; the history in the cabinet does. */
    Release.OwnerMessage reported(int needed, String cabinet) {
        String text = reportedText.formatted(needed, cabinet);
        return new Release.OwnerMessage(reportedSubject, text, text, reportedSms.formatted(cabinet));
    }

    /** The report ended without a confirmation. */
    Release.OwnerMessage reportEnded(String cabinet) {
        String text = endedText.formatted(cabinet);
        return new Release.OwnerMessage(endedSubject, text, text, endedSms.formatted(cabinet));
    }

    /**
     * {@code state} is a value of {@code confirmation_notice.told}; {@code reported}: a trusted person started the
     * confirmations, not the owner's silence.
     */
    Release.OwnerMessage message(String state, boolean reported, @Nullable String person, int count, int needed,
            String cabinet) {
        String cause = reported ? afterReport : afterSilence;
        boolean withdrawal = "WITHDRAWN".equals(state);
        boolean ignored = "NOT_COUNTED".equals(state);
        String subject = withdrawal ? withdrawnSubject : ignored ? notCountedSubject : confirmedSubject;
        String sms = withdrawal ? withdrawnSms : ignored ? notCountedSms : confirmedSms;
        String text = withdrawal ? withdrawn : confirmed;
        String extra = ignored ? notCounted : "";
        String name = person == null ? somebody : "«" + person + "»";
        return new Release.OwnerMessage(subject.formatted(count, needed),
                text.formatted(name, extra, count, needed, cabinet, cause),
                text.formatted(somebody, extra, count, needed, cabinet, cause), sms.formatted(count, needed, cabinet));
    }

    static ConfirmationTexts of(String language) {
        return "kk".equals(language) ? KK : RU;
    }
}
