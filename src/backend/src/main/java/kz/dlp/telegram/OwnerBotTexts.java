package kz.dlp.telegram;

import org.jspecify.annotations.Nullable;

/**
 * The bot's texts for owners: binding the owner's Telegram account and the answers to the check-in button. Plain
 * text, Russian and Kazakh; the templates of DIP-46 will replace them.
 */
enum OwnerBotTexts {

    RU("Готово: этот Telegram привязан к вашему аккаунту MURA. Сюда будут приходить проверки «Я в порядке» и "
                    + "уведомления.",
            "Ссылка для привязки недействительна: она устарела, уже использована или заменена новой. Создайте новую "
                    + "в кабинете.",
            "Этот Telegram уже привязан к другому аккаунту MURA. Сначала отвяжите его там.",
            "Спасибо, ответ записан.",
            "Эта проверка уже не действует."),
    KK("Дайын: бұл Telegram сіздің MURA аккаунтыңызға байланыстырылды. «Мен аманмын» тексерулері мен хабарламалар "
                    + "осында келеді.",
            "Байланыстыру сілтемесі жарамсыз: мерзімі өткен, қолданылған немесе жаңасымен ауыстырылған. Кабинетте "
                    + "жаңасын жасаңыз.",
            "Бұл Telegram басқа MURA аккаунтына байланыстырылған. Алдымен оны сол жерде ажыратыңыз.",
            "Рақмет, жауабыңыз жазылды.",
            "Бұл тексеру енді жарамсыз.");

    final String linked;
    final String linkInvalid;
    final String taken;
    final String checkInAnswered;
    final String checkInGone;

    OwnerBotTexts(String linked, String linkInvalid, String taken, String checkInAnswered, String checkInGone) {
        this.linked = linked;
        this.linkInvalid = linkInvalid;
        this.taken = taken;
        this.checkInAnswered = checkInAnswered;
        this.checkInGone = checkInGone;
    }

    static OwnerBotTexts of(@Nullable String telegramLanguage) {
        return telegramLanguage != null && telegramLanguage.startsWith("kk") ? KK : RU;
    }
}
