package kz.dlp.trust;

import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import kz.dlp.notifications.TelegramMessenger;
import kz.dlp.shared.security.WebOrigins;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Notices to an owner about one of their persons (FR-NOT-05, FR-TRU-06, FR-CRY-17), in the owner's language: by email,
 * and by Telegram once the owner linked it (contract, "The owner's channels"). A notice names the person as the owner typed the
 * name, and never a capsule (FR-NOT-07). The wording follows the DIP-46 copy review.
 */
@Component
class PersonNotices {

    private final EmailSender sender;
    private final TelegramMessenger telegram;
    private final WebOrigins origins;

    PersonNotices(EmailSender sender, TelegramMessenger telegram, WebOrigins origins) {
        this.sender = sender;
        this.telegram = telegram;
        this.origins = origins;
    }

    /** A key check failed: the phone did not prove that it still holds the key. */
    void keyCheckFailed(PersonRepository.Link link) {
        send(link, "MURA: ключ не прошёл проверку", """
                Здравствуйте!

                %s: проверка ключа не прошла. Телефон не подтвердил, что хранит ключ, код которого вы сверяли. Возможно, ключ потерян.

                Свяжитесь с этим человеком. Если ключ потерян, человек сообщит об этом в Mini App и создаст новый. Тогда сверьте код безопасности нового ключа в кабинете. После сверки кабинет сам обновит доли:

                %s

                MURA
                """, "MURA: кілт тексеруден өтпеді", """
                Сәлеметсіз бе!

                %s: кілтті тексеру сәтсіз аяқталды. Телефон сіз коды салыстырған кілтті сақтап тұрғанын растамады. Кілт жоғалған болуы мүмкін.

                Осы адаммен байланысыңыз. Кілт жоғалса, адам бұл туралы Mini App-та хабарлап, жаңа кілт жасайды. Содан кейін кабинетте жаңа кілттің қауіпсіздік кодын салыстырыңыз. Салыстырғаннан кейін кабинет үлестерді өзі жаңартады:

                %s

                MURA
                """);
    }

    /** Two requests to check the key stayed without a reaction (FR-CRY-10): nobody knows whether it is there. */
    void keyCheckMissed(PersonRepository.Link link) {
        send(link, "MURA: ключ давно не проверялся", """
                Здравствуйте!

                %s: проверка ключа не пройдена вовремя. Мы дважды просили открыть приложение в Telegram, но ответа нет. Мы не знаем, на месте ли ключ.

                Свяжитесь с этим человеком и попросите открыть MURA в Telegram: приложение проверит ключ или поможет создать новый. Список людей — в кабинете:

                %s

                MURA
                """, "MURA: кілт көптен бері тексерілмеді", """
                Сәлеметсіз бе!

                %s: кілт уақытында тексерілмеді. Біз Telegram-дағы қосымшаны ашуды екі рет сұрадық, бірақ жауап жоқ. Кілттің орнында екенін білмейміз.

                Осы адаммен байланысып, Telegram-да MURA қосымшасын ашуын сұраңыз: қосымша кілтті тексереді немесе жаңасын жасауға көмектеседі. Адамдар тізімі кабинетте:

                %s

                MURA
                """);
    }

    /** The person reported the key lost. */
    void keyLost(PersonRepository.Link link) {
        send(link, "MURA: ключ потерян", """
                Здравствуйте!

                %s сообщает, что ключ потерян: новый телефон, переустановка Telegram или очищенное хранилище. То, что зашифровано для старого ключа, этот человек больше открыть не может.

                Когда человек создаст новый ключ, сверьте его код безопасности. До этого настройка может быть не готова. Откройте кабинет: он сам обновит доли и покажет, что нужно сделать:

                %s

                MURA
                """, "MURA: кілт жоғалды", """
                Сәлеметсіз бе!

                %s кілттің жоғалғанын хабарлады: жаңа телефон, Telegram қайта орнатылды немесе қойма тазаланды. Ескі кілтке шифрланғанды бұл адам енді аша алмайды.

                Адам жаңа кілт жасағанда, оның қауіпсіздік кодын салыстырыңыз. Оған дейін баптау дайын болмауы мүмкін. Кабинетті ашыңыз: ол үлестерді өзі жаңартып, не істеу керегін көрсетеді:

                %s

                MURA
                """);
    }

    /** The person registered a new key after a loss; it is unverified until the owner compares its code. */
    void newKey(PersonRepository.Link link) {
        send(link, "MURA: новый ключ, сверьте код", """
                Здравствуйте!

                %s: новый ключ вместо потерянного. Сверьте код безопасности нового ключа с этим человеком лично или по телефону и подтвердите его в кабинете. До сверки новый ключ не получает долей. Старые доли новым ключом не открыть, поэтому после сверки кабинет сам создаст новые.

                %s

                MURA
                """, "MURA: жаңа кілт, кодты салыстырыңыз", """
                Сәлеметсіз бе!

                %s жоғалған кілттің орнына жаңа кілт жасады. Жаңа кілттің қауіпсіздік кодын осы адаммен жеке немесе телефон арқылы салыстырып, кабинетте растаңыз. Салыстырғанға дейін жаңа кілтке үлес берілмейді. Ескі үлестерді жаңа кілтпен ашуға болмайды, сондықтан салыстырғаннан кейін кабинет жаңаларын өзі жасайды.

                %s

                MURA
                """);
    }

    /** The person gave up their roles with this owner; the name and phone are already deleted (FR-INV-08). */
    void roleDeclined(PersonRepository.Link link) {
        send(link, "MURA: отказ от участия", """
                Здравствуйте!

                %s: отказ от участия. Человек отказался от своей роли в Telegram. Имя и номер удалены из списка.

                Если это было доверенное лицо, откройте кабинет: он сам обновит ключи капсул. Если это был получатель, проверьте капсулы, где он указан. Можно пригласить другого человека:

                %s

                MURA
                """, "MURA: қатысудан бас тарту", """
                Сәлеметсіз бе!

                %s: қатысудан бас тарту. Адам Telegram-да өз рөлінен бас тартты. Аты мен нөмірі тізімнен өшірілді.

                Егер бұл сенімді адам болса, кабинетті ашыңыз: ол капсулалардың кілттерін өзі жаңартады. Егер бұл алушы болса, ол көрсетілген капсулаларды тексеріңіз. Басқа адамды шақыруға болады:

                %s

                MURA
                """);
    }

    private void send(PersonRepository.Link link, String subjectRu, String textRu, String subjectKk, String textKk) {
        boolean kazakh = "kk".equals(link.ownerLanguage());
        String name = link.name() != null ? "«" + link.name() + "»" : kazakh ? "Қатысушы" : "Участник";
        String cabinet = origins.primary() + "/";
        String subject = kazakh ? subjectKk : subjectRu;
        String text = (kazakh ? textKk : textRu).formatted(name, cabinet);
        sender.sendAfterCommit(new EmailMessage(link.ownerEmail(), subject, text));
        Long ownerTelegram = link.ownerTelegram();
        if (ownerTelegram != null) {
            afterCommit(() -> telegram.send(ownerTelegram, subject + "\n\n" + text));
        }
    }

    private static void afterCommit(Runnable send) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send.run();
            }
        });
    }
}
