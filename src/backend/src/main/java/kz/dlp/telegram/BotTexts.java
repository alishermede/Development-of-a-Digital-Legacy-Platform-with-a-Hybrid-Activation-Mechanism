package kz.dlp.telegram;

import org.jspecify.annotations.Nullable;

/**
 * Texts of the bot's invitation dialog in Russian and Kazakh (FR-INV-04, FR-INV-08). Plain text without markup, so a
 * name the owner typed cannot change the message's form. No capsule title or content (FR-NOT-07). The wording follows
 * the DIP-46 copy review; the Kazakh texts still need a fluent reader on the stand.
 */
enum BotTexts {

    RU("""
            Здравствуйте! %s приглашает вас в MURA — сервис цифрового наследия.""",
            """
            Ваша роль — доверенное лицо. Если %s долго не будет отвечать на регулярные проверки связи, бот попросит \
            вас подтвердить, что случилось что-то серьёзное. Если вы узнаете об этом раньше, сообщите сами в \
            приложении. Содержимого капсул вы не увидите.""",
            """
            Ваша роль — получатель. Вы получите то, что для вас оставлено, только когда нужное число \
            доверенных лиц подтвердит событие и закончится период ожидания, во время которого владелец может всё \
            отменить. До этого вы ничего не увидите.""",
            """
            Участие добровольное: вы можете отказаться в любой момент.

            Чтобы принять приглашение, нажмите кнопку «Поделиться номером» ниже: мы сравним номер с указанным в \
            приглашении. Имя и номер из приглашения используются только для него. Если вы откажетесь, они \
            будут удалены. Если не ответите за 14 дней, ссылка перестанет действовать, а имя и номер будут удалены \
            в течение следующих 24 часов.""",
            "Поделиться номером",
            "Отправьте свой номер кнопкой «Поделиться номером». Пересланный чужой контакт не подходит.",
            "Этот номер не совпадает с номером в приглашении. Попросите владельца проверить номер и отправить "
                    + "приглашение снова.",
            "Номер подтверждён.",
            "Откройте приглашение: в нём его можно принять или отказаться.",
            "Открыть приглашение",
            "Mini App недоступен: стенд запущен без HTTPS-адреса.",
            "Ссылка-приглашение недействительна: она устарела, уже использована или заменена новой. Попросите "
                    + "владельца отправить приглашение снова.",
            "Сначала откройте ссылку из приглашения, затем поделитесь номером.",
            "Вы уже связаны с этим владельцем через другое приглашение.",
            "Это бот MURA. Он работает по ссылкам-приглашениям: откройте ссылку, которую вам прислали."),

    KK("""
            Сәлеметсіз бе! %s сізді MURA цифрлық мұра сервисіне шақырады.""",
            """
            Сіздің рөліңіз — сенімді адам. Егер %s тұрақты байланыс тексерулеріне ұзақ уақыт жауап бермесе, бот \
            сізден маңызды бірдеңе болғанын растауды сұрайды. Бұл туралы ертерек білсеңіз, қосымшада өзіңіз хабарлаңыз. \
            Капсулалардың мазмұнын сіз көрмейсіз.""",
            """
            Сіздің рөліңіз — алушы. Сізге арнап қалдырылған нәрсені қажетті сенімді адамдар \
            оқиғаны растап, күту кезеңі аяқталғанда ғана аласыз. Бұл кезеңде иесі бәрін тоқтата алады. Оған дейін сіз ештеңе көрмейсіз.""",
            """
            Қатысу ерікті: кез келген уақытта бас тартуға болады.

            Шақыруды қабылдау үшін төмендегі «Нөмірмен бөлісу» батырмасын басыңыз: біз нөмірді шақырудағы нөмірмен \
            салыстырамыз. Шақырудағы аты-жөн мен нөмір тек осы шақыру үшін қолданылады. Бас тартсаңыз, олар \
            жойылады. 14 күн ішінде жауап бермесеңіз, сілтеме жарамсыз болады, ал аты-жөн мен нөмір келесі 24 сағат \
            ішінде жойылады.""",
            "Нөмірмен бөлісу",
            "Өз нөміріңізді «Нөмірмен бөлісу» батырмасы арқылы жіберіңіз. Басқа адамның контактісі жарамайды.",
            "Бұл нөмір шақырудағы нөмірге сәйкес келмейді. Иесінен нөмірді тексеріп, шақыруды қайта жіберуін "
                    + "сұраңыз.",
            "Нөмір расталды.",
            "Шақыруды ашыңыз: онда оны қабылдауға немесе бас тартуға болады.",
            "Шақыруды ашу",
            "Mini App қолжетімсіз: стенд HTTPS мекенжайынсыз іске қосылған.",
            "Шақыру сілтемесі жарамсыз: мерзімі өткен, қолданылған немесе жаңасымен ауыстырылған. Иесінен шақыруды "
                    + "қайта жіберуін сұраңыз.",
            "Алдымен шақырудағы сілтемені ашыңыз, содан кейін нөміріңізбен бөлісіңіз.",
            "Сіз бұл иемен басқа шақыру арқылы байланыстысыз.",
            "Бұл — MURA боты. Ол шақыру сілтемелері арқылы жұмыс істейді: сізге жіберілген сілтемені ашыңыз.");

    private final String greeting;
    private final String trustedPerson;
    private final String recipient;
    private final String consent;
    final String shareNumber;
    final String ownContactOnly;
    final String numberMismatch;
    final String numberConfirmed;
    final String openInvitation;
    final String openInvitationButton;
    final String noHttps;
    final String linkInvalid;
    final String openLinkFirst;
    final String alreadyLinked;
    final String help;

    BotTexts(String greeting, String trustedPerson, String recipient, String consent, String shareNumber,
            String ownContactOnly, String numberMismatch, String numberConfirmed, String openInvitation,
            String openInvitationButton, String noHttps, String linkInvalid, String openLinkFirst,
            String alreadyLinked, String help) {
        this.greeting = greeting;
        this.trustedPerson = trustedPerson;
        this.recipient = recipient;
        this.consent = consent;
        this.shareNumber = shareNumber;
        this.ownContactOnly = ownContactOnly;
        this.numberMismatch = numberMismatch;
        this.numberConfirmed = numberConfirmed;
        this.openInvitation = openInvitation;
        this.openInvitationButton = openInvitationButton;
        this.noHttps = noHttps;
        this.linkInvalid = linkInvalid;
        this.openLinkFirst = openLinkFirst;
        this.alreadyLinked = alreadyLinked;
        this.help = help;
    }

    /** Kazakh for a Telegram app in Kazakh, otherwise Russian. */
    static BotTexts of(@Nullable String telegramLanguage) {
        return telegramLanguage != null && telegramLanguage.startsWith("kk") ? KK : RU;
    }

    /** The welcome message (FR-INV-04): who invites, the roles, that taking part is voluntary, the consent notice. */
    String welcome(String ownerName, boolean asTrustedPerson, boolean asRecipient) {
        StringBuilder text = new StringBuilder(greeting.formatted(ownerName));
        if (asTrustedPerson) {
            text.append("\n\n").append(trustedPerson.formatted(ownerName));
        }
        if (asRecipient) {
            text.append("\n\n").append(recipient);
        }
        return text.append("\n\n").append(consent).toString();
    }
}
