package kz.dlp.telegram;

import java.time.Instant;
import kz.dlp.activation.ActivationEngine;
import kz.dlp.activation.OwnerChannels;
import kz.dlp.shared.clock.SecurityClock;
import kz.dlp.shared.security.WebOrigins;
import kz.dlp.trust.Invitations;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Contact;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardRemove;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.api.objects.webapp.WebAppInfo;

/**
 * The one handler of bot updates, for long polling now and the webhook later (ADR 0004). The invitation dialog
 * (contract, "Invitations"; FR-INV-04, FR-INV-05):
 *
 * <ol>
 *   <li>{@code /start inv_<token>}: the welcome message and a button that shares the person's own contact;</li>
 *   <li>a contact: counts only if {@code contact.user_id} equals the sender, and its number must be the invited one;
 *       then the invitation is bound to this Telegram user;</li>
 *   <li>an inline button opens the Mini App at {@code <web origin>/mini?invitation=<token>}. Never a reply keyboard
 *       button: Telegram gives that Mini App empty {@code initData}.</li>
 * </ol>
 *
 * {@code /start own_<token>} with the owner's link from the cabinet binds the owner's Telegram account (contract,
 * "The owner's channels"). Only private chats with people are answered. The texts never repeat the invited number.
 */
@Component
class BotUpdates {

    private final Invitations invitations;
    private final OwnerChannels ownerChannels;
    private final ActivationEngine activation;
    private final StartedInvitations started;
    private final TelegramGateway telegram;
    private final WebOrigins origins;
    private final SecurityClock clock;

    BotUpdates(Invitations invitations, OwnerChannels ownerChannels, ActivationEngine activation,
            StartedInvitations started, TelegramGateway telegram, WebOrigins origins, SecurityClock clock) {
        this.invitations = invitations;
        this.ownerChannels = ownerChannels;
        this.activation = activation;
        this.started = started;
        this.telegram = telegram;
        this.origins = origins;
        this.clock = clock;
    }

    void handle(Update update) {
        if (update.hasCallbackQuery()) {
            callback(update.getCallbackQuery());
            return;
        }
        if (!update.hasMessage()) {
            return;
        }
        Message message = update.getMessage();
        User from = message.getFrom();
        if (!message.isUserMessage() || from == null || Boolean.TRUE.equals(from.getIsBot())) {
            return;
        }
        BotTexts texts = BotTexts.of(from.getLanguageCode());
        if (message.hasContact()) {
            contact(message.getChatId(), from.getId(), message.getContact(), texts);
        } else if (message.hasText() && (message.getText().equals("/start")
                || message.getText().startsWith("/start "))) {
            start(message.getChatId(), from.getId(), message.getText().substring("/start".length()).strip(), texts);
        } else {
            send(message.getChatId(), texts.help, null);
        }
    }

    private void start(long chatId, long telegramUserId, String parameter, BotTexts texts) {
        if (parameter.startsWith(OwnerChannels.START_PREFIX)) {
            bindOwner(chatId, telegramUserId, parameter.substring(OwnerChannels.START_PREFIX.length()), texts);
            return;
        }
        if (!parameter.startsWith(Invitations.START_PREFIX)) {
            send(chatId, texts.help, null);
            return;
        }
        String token = parameter.substring(Invitations.START_PREFIX.length());
        Invitations.ForBot invitation = invitations.forBot(token, telegramUserId).orElse(null);
        if (invitation == null) {
            send(chatId, texts.linkInvalid, null);
            return;
        }
        started.remember(telegramUserId, token, clock.now());
        KeyboardButton share = KeyboardButton.builder().text(texts.shareNumber).requestContact(true).build();
        send(chatId, texts.welcome(invitation.ownerName(), invitation.trustedPerson(), invitation.recipient()),
                ReplyKeyboardMarkup.builder().keyboardRow(new KeyboardRow(share)).resizeKeyboard(true)
                        .oneTimeKeyboard(true).build());
    }

    private void contact(long chatId, long telegramUserId, Contact contact, BotTexts texts) {
        // A forwarded contact of someone else carries their user_id or none (FR-INV-05).
        if (contact.getUserId() == null || contact.getUserId() != telegramUserId) {
            send(chatId, texts.ownContactOnly, null);
            return;
        }
        Instant now = clock.now();
        String token = started.token(telegramUserId, now);
        if (token == null) {
            send(chatId, texts.openLinkFirst, removeKeyboard());
            return;
        }
        switch (invitations.bindContact(token, telegramUserId, contact.getPhoneNumber())) {
            case BOUND -> {
                started.forget(telegramUserId);
                send(chatId, texts.numberConfirmed, removeKeyboard());
                openMiniApp(chatId, token, texts);
            }
            case NUMBER_MISMATCH -> send(chatId, texts.numberMismatch, null);
            case ALREADY_LINKED -> {
                started.forget(telegramUserId);
                send(chatId, texts.alreadyLinked, removeKeyboard());
            }
            case GONE -> {
                started.forget(telegramUserId);
                send(chatId, texts.linkInvalid, removeKeyboard());
            }
        }
    }

    // Telegram opens a Mini App only from an HTTPS address; a local stand without a tunnel has none.
    private void openMiniApp(long chatId, String token, BotTexts texts) {
        String origin = origins.primary();
        if (!origin.startsWith("https://")) {
            send(chatId, texts.noHttps, null);
            return;
        }
        InlineKeyboardButton open = InlineKeyboardButton.builder().text(texts.openInvitationButton)
                .webApp(WebAppInfo.builder().url(origin + "/mini?invitation=" + token).build()).build();
        send(chatId, texts.openInvitation, InlineKeyboardMarkup.builder().keyboardRow(new InlineKeyboardRow(open))
                .build());
    }

    // The "I'm OK" button of a check-in: counts only for the owner's linked account and the current step.
    private void callback(CallbackQuery query) {
        OwnerBotTexts owner = OwnerBotTexts.of(query.getFrom().getLanguageCode());
        String data = query.getData();
        String answer = null;
        if (data != null && data.startsWith(ActivationEngine.CALLBACK_PREFIX)) {
            ActivationEngine.TelegramAnswer result = ActivationEngine.TelegramAnswer.GONE;
            try {
                result = activation.answerByTelegram(data.substring(ActivationEngine.CALLBACK_PREFIX.length()),
                        query.getFrom().getId());
            } catch (RuntimeException failed) {
                // For example an account deleted meanwhile: the button then has nothing to answer.
            }
            answer = result == ActivationEngine.TelegramAnswer.ANSWERED ? owner.checkInAnswered : owner.checkInGone;
        }
        telegram.answer(AnswerCallbackQuery.builder().callbackQueryId(query.getId()).text(answer).build());
    }

    // The owner's link from the cabinet: binds this Telegram account to the owner for check-ins and notices.
    private void bindOwner(long chatId, long telegramUserId, String token, BotTexts texts) {
        OwnerBotTexts owner = texts == BotTexts.KK ? OwnerBotTexts.KK : OwnerBotTexts.RU;
        send(chatId, switch (ownerChannels.bindTelegram(token, telegramUserId)) {
            case BOUND -> owner.linked;
            case GONE -> owner.linkInvalid;
            case TAKEN -> owner.taken;
        }, null);
    }

    private static ReplyKeyboardRemove removeKeyboard() {
        return ReplyKeyboardRemove.builder().removeKeyboard(true).build();
    }

    private void send(long chatId, String text, @Nullable ReplyKeyboard markup) {
        telegram.send(SendMessage.builder().chatId(chatId).text(text).replyMarkup(markup).build());
    }
}
