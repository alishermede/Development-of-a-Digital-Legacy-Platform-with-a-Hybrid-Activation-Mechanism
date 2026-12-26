package kz.dlp.activation;

/**
 * Texts about a released capsule that did not open (FR-CRY-15), in Russian and Kazakh: the request to trusted persons,
 * the news of a new share to the recipient, and the notice to the owner. No title, and nobody but the owner is named
 * (FR-NOT-07); the Kazakh texts still need a fluent reader.
 */
enum InvalidShareTexts {

    RU("MURA: получатель не может открыть капсулу, которую оставил человек по имени %s: какая-то часть ключа не "
                    + "подошла. Откройте приложение и передайте свою часть ключа.",
            "MURA: для капсулы пришла новая часть ключа. Откройте приложение и попробуйте открыть капсулу ещё раз.",
            "MURA: получатель не смог открыть капсулу",
            """
                    Здравствуйте!

                    Ваши капсулы переданы, но один из получателей не смог открыть свою: какая-то часть ключа не \
                    подошла. Мы попросили доверенных лиц передать свои части ключа. От вас ничего не требуется.

                    %s

                    MURA
                    """),
    KK("MURA: алушы %s қалдырған капсуланы аша алмай тұр: кілттің бір бөлігі сәйкес келмеді. Қосымшаны ашып, "
                    + "кілттің өзіңіздегі бөлігін жіберіңіз.",
            "MURA: капсула үшін кілттің жаңа бөлігі келді. Қосымшада капсуланы қайта ашып көріңіз.",
            "MURA: алушы капсуланы аша алмады",
            """
                    Сәлеметсіз бе!

                    Капсулаларыңыз берілді, бірақ алушылардың бірі өз капсуласын аша алмады: кілттің бір бөлігі \
                    сәйкес келмеді. Сенімді адамдардан кілттің өздеріндегі бөлігін жіберуді сұрадық. Сізден ештеңе \
                    талап етілмейді.

                    %s

                    MURA
                    """);

    final String askTrusted;
    final String newShare;
    final String ownerSubject;
    final String owner;

    InvalidShareTexts(String askTrusted, String newShare, String ownerSubject, String owner) {
        this.askTrusted = askTrusted;
        this.newShare = newShare;
        this.ownerSubject = ownerSubject;
        this.owner = owner;
    }

    static InvalidShareTexts of(String language) {
        return "kk".equals(language) ? KK : RU;
    }
}
