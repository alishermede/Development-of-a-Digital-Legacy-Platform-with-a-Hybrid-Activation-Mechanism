package kz.dlp.auth;

import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import kz.dlp.shared.security.WebOrigins;
import org.springframework.stereotype.Component;

/**
 * The emails of registration, in the owner's language. The confirmation link carries its token in the fragment, so it
 * never reaches a server log or a {@code Referer} (contract, {@code register}).
 */
@Component
class AuthEmails {

    private final EmailSender sender;
    private final WebOrigins origins;

    AuthEmails(EmailSender sender, WebOrigins origins) {
        this.sender = sender;
        this.origins = origins;
    }

    /** The link that creates the account of a pending registration. */
    void confirmation(String email, String language, String token) {
        String link = origins.primary() + "/#confirm-email=" + token;
        sender.sendAfterCommit(switch (language) {
            case "kk" -> new EmailMessage(email, "MURA: электрондық поштаны растаңыз", """
                    Сәлеметсіз бе!

                    Осы мекенжаймен MURA-да тіркелу басталды. Аккаунтты ашу үшін 24 сағат ішінде сілтемені ашыңыз:

                    %s

                    Егер сіз тіркелмеген болсаңыз, ештеңе істемеңіз: растаусыз аккаунт ашылмайды.

                    MURA
                    """.formatted(link));
            default -> new EmailMessage(email, "MURA: подтвердите адрес почты", """
                    Здравствуйте!

                    С этим адресом начали регистрацию в MURA. Чтобы создать аккаунт, откройте ссылку в течение 24 часов:

                    %s

                    Если вы не регистрировались, ничего не делайте: без подтверждения аккаунт не появится.

                    MURA
                    """.formatted(link));
        });
    }

    /** Someone registered an address that already has an account (NFR-SEC-13); nothing was changed. */
    void registrationAttempt(String email, String language) {
        sender.sendAfterCommit(switch (language) {
            case "kk" -> new EmailMessage(email, "MURA: сіздің мекенжайыңызбен тіркелу әрекеті", """
                    Сәлеметсіз бе!

                    Біреу осы мекенжаймен MURA-да тіркелмек болды, бірақ бұл мекенжаймен аккаунт бұрыннан тіркелген. Жаңа аккаунт ашылған жоқ, сіздің аккаунтыңыз өзгерген жоқ.

                    Егер бұл сіз болсаңыз, мастер-құпиясөзбен кіріңіз. Оны ұмытсаңыз, қалпына келтіру кілтін пайдаланыңыз.

                    MURA
                    """);
            default -> new EmailMessage(email, "MURA: попытка регистрации с вашим адресом", """
                    Здравствуйте!

                    Кто-то пытался зарегистрироваться в MURA с этим адресом, но у него уже есть аккаунт. Новый аккаунт не создан, ваш аккаунт не изменился.

                    Если это были вы, войдите с мастер-паролем. Если вы его забыли, воспользуйтесь ключом восстановления.

                    MURA
                    """);
        });
    }
}
