package kz.dlp.trust;

import kz.dlp.notifications.EmailMessage;
import kz.dlp.notifications.EmailSender;
import kz.dlp.shared.security.WebOrigins;
import org.springframework.stereotype.Component;

/**
 * Notices to an owner about one of their persons (FR-NOT-05, FR-TRU-06, FR-CRY-17), in the owner's language. Email is
 * the owner's only channel until their Telegram channel exists. A notice names the person as the owner typed the
 * name, and never a capsule (FR-NOT-07). The wording follows the DIP-46 copy review.
 */
@Component
class PersonNotices {

    private final EmailSender sender;
    private final WebOrigins origins;

    PersonNotices(EmailSender sender, WebOrigins origins) {
        this.sender = sender;
        this.origins = origins;
    }

    /** A key check failed: the phone did not prove that it still holds the key. */
    void keyCheckFailed(PersonRepository.Link link) {
        send(link, "MURA: ключ не прошёл проверку", """
                Здравствуйте!

                %s: проверка ключа не прошла. Телефон не подтвердил, что хранит ключ, код которого вы сверяли. Возможно, ключ потерян.

                Свяжитесь с этим человеком. Если ключ потерян, человек сообщит об этом в Mini App и создаст новый. Тогда сверьте код безопасности нового ключа и пересоздайте доли в кабинете:

                %s

                MURA
                """, "MURA: кілт тексеруден өтпеді", """
                Сәлеметсіз бе!

                %s: кілтті тексеру сәтсіз аяқталды. Телефон сіз коды салыстырған кілтті сақтап тұрғанын растамады. Кілт жоғалған болуы мүмкін.

                Осы адаммен байланысыңыз. Кілт жоғалса, адам бұл туралы Mini App-та хабарлап, жаңа кілт жасайды. Содан кейін жаңа кілттің қауіпсіздік кодын салыстырып, кабинетте үлестерді қайта жасаңыз:

                %s

                MURA
                """);
    }

    /** The person reported the key lost. */
    void keyLost(PersonRepository.Link link) {
        send(link, "MURA: ключ потерян", """
                Здравствуйте!

                %s сообщает, что ключ потерян: новый телефон, переустановка Telegram или очищенное хранилище. То, что зашифровано для старого ключа, этот человек больше открыть не может.

                Пока человек не создаст новый ключ, а вы не сверите его код безопасности и не пересоздадите доли, настройка не готова. Подробности в кабинете:

                %s

                MURA
                """, "MURA: кілт жоғалды", """
                Сәлеметсіз бе!

                %s кілттің жоғалғанын хабарлады: жаңа телефон, Telegram қайта орнатылды немесе қойма тазаланды. Ескі кілтке шифрланғанды бұл адам енді аша алмайды.

                Адам жаңа кілт жасап, сіз оның қауіпсіздік кодын салыстырып, үлестерді қайта жасағанша, баптау дайын емес. Толығырақ кабинетте:

                %s

                MURA
                """);
    }

    /** The person registered a new key after a loss; it is unverified until the owner compares its code. */
    void newKey(PersonRepository.Link link) {
        send(link, "MURA: новый ключ, сверьте код", """
                Здравствуйте!

                %s: новый ключ вместо потерянного. Сверьте код безопасности нового ключа с этим человеком лично или по телефону, а потом пересоздайте доли. До сверки новый ключ не получает долей. Старые доли новым ключом не открыть: их создают заново.

                %s

                MURA
                """, "MURA: жаңа кілт, кодты салыстырыңыз", """
                Сәлеметсіз бе!

                %s жоғалған кілттің орнына жаңа кілт жасады. Жаңа кілттің қауіпсіздік кодын осы адаммен жеке немесе телефон арқылы салыстырып, содан кейін үлестерді қайта жасаңыз. Салыстырғанға дейін жаңа кілтке үлес берілмейді. Ескі үлестерді жаңа кілтпен ашуға болмайды: олар қайта жасалады.

                %s

                MURA
                """);
    }

    /** The person gave up their roles with this owner; the name and phone are already deleted (FR-INV-08). */
    void roleDeclined(PersonRepository.Link link) {
        send(link, "MURA: отказ от участия", """
                Здравствуйте!

                %s: отказ от участия. Человек отказался от своей роли в Telegram. Имя и номер удалены из списка.

                Если это было доверенное лицо, пересоздайте доли; если получатель, измените капсулы, где он указан. Можно пригласить другого человека:

                %s

                MURA
                """, "MURA: қатысудан бас тарту", """
                Сәлеметсіз бе!

                %s: қатысудан бас тарту. Адам Telegram-да өз рөлінен бас тартты. Аты мен нөмірі тізімнен өшірілді.

                Егер бұл сенімді адам болса, үлестерді қайта жасаңыз; алушы болса, ол көрсетілген капсулаларды өзгертіңіз. Басқа адамды шақыруға болады:

                %s

                MURA
                """);
    }

    private void send(PersonRepository.Link link, String subjectRu, String textRu, String subjectKk, String textKk) {
        boolean kazakh = "kk".equals(link.ownerLanguage());
        String name = link.name() != null ? "«" + link.name() + "»" : kazakh ? "Қатысушы" : "Участник";
        String cabinet = origins.primary() + "/";
        sender.sendAfterCommit(kazakh
                ? new EmailMessage(link.ownerEmail(), subjectKk, textKk.formatted(name, cabinet))
                : new EmailMessage(link.ownerEmail(), subjectRu, textRu.formatted(name, cabinet)));
    }
}
