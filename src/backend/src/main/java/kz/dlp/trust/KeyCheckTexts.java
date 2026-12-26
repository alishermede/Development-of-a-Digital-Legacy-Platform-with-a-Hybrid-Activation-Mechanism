package kz.dlp.trust;

import org.jspecify.annotations.Nullable;

/**
 * The bot's messages about the regular key check (FR-CRY-10, FR-TRU-07), in Russian and Kazakh. One message serves
 * every owner of the person, so it names none of them, and it tells nothing about a capsule (FR-NOT-07). The Kazakh
 * texts still need a fluent reader.
 */
enum KeyCheckTexts {

    RU("MURA: пора проверить ключ. Раз в полгода мы убеждаемся, что ключ в вашем телефоне на месте. Откройте "
                    + "приложение: оно само проверит ключ.",
            "MURA: напоминаем о проверке ключа. Откройте приложение: оно проверит ключ, а если его больше нет, "
                    + "подскажет, что делать.",
            "Проверить ключ",
            " Откройте бота: %s"),
    KK("MURA: кілтті тексеретін уақыт келді. Жарты жылда бір рет телефоныңыздағы кілттің орнында екенін тексереміз. "
                    + "Қосымшаны ашыңыз: ол кілтті өзі тексереді.",
            "MURA: кілтті тексеру туралы еске саламыз. Қосымшаны ашыңыз: ол кілтті тексереді, ал кілт жоғалса, не "
                    + "істеу керегін айтады.",
            "Кілтті тексеру",
            " Ботты ашыңыз: %s");

    final String request;
    final String reminder;
    final String button;
    final String smsBot;

    KeyCheckTexts(String request, String reminder, String button, String smsBot) {
        this.request = request;
        this.reminder = reminder;
        this.button = button;
        this.smsBot = smsBot;
    }

    static KeyCheckTexts of(@Nullable String language) {
        return "kk".equals(language) ? KK : RU;
    }
}
