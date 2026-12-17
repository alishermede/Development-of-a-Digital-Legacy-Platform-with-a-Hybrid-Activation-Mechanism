package kz.dlp.telegram;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

/** Sends a message of the SMS emulator bot; whether Telegram accepted it. Tests record the messages instead. */
interface SmsEmulatorTransport {

    boolean send(SendMessage message);
}
