package kz.dlp.notifications;

/**
 * Sends emails. Delivery never changes an answer of the API: an email is handed to the mail server after the
 * current transaction commits (at once when there is none), on another thread, so it adds no time to the response
 * and a failed delivery fails nothing (contract, {@code register}).
 */
public interface EmailSender {

    void sendAfterCommit(EmailMessage message);
}
