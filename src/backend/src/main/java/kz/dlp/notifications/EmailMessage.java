package kz.dlp.notifications;

/** A plain-text email to one address. */
public record EmailMessage(String to, String subject, String text) {
}
