package kz.dlp.notifications;

/**
 * Sends SMS. In development the SMS emulator stands in for an SMS provider (stage plan, 3.2): a phone that started
 * the emulator bot and shared its own number gets, as a Telegram message, what the system would send to that number
 * by SMS. The emulator goes through Telegram like the main bot, so it is not an independent channel; a real provider
 * replaces only the implementation.
 */
public interface SmsGateway {

    /**
     * Sends one message to a number in the form {@code +7} and 10 digits; whether the gateway accepted it. Acceptance
     * is the transport confirmation of FR-NOT-12, never proof that a person read the message. Never throws: a failure
     * is {@code false}.
     */
    boolean send(String phone, String text);
}
