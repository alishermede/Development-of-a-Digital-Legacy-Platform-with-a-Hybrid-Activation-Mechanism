package kz.dlp.telegram;

import kz.dlp.notifications.DeliveryResult;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;

/** Sends a message of the SMS emulator bot. Tests record the messages instead. */
interface SmsEmulatorTransport {

    DeliveryResult send(SendMessage message);
}
