package kz.dlp.notifications;

/**
 * Sends emails. Delivery never changes an answer of the API: an email is handed to the mail server after the
 * current transaction commits (at once when there is none), on another thread, so it adds no time to the response
 * and a failed delivery fails nothing (contract, {@code register}).
 */
public interface EmailSender {

    void sendAfterCommit(EmailMessage message);

    /**
     * Hands the email to the mail server now, in the calling thread; whether the server accepted it. For notices whose
     * transport must be confirmed before the state moves on (FR-NOT-14). Never throws: a failure is {@code false}.
     */
    boolean sendNow(EmailMessage message);
}
