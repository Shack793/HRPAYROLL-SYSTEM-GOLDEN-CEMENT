package com.pms.finance.notifications;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface NotificationsApi {

    /**
     * Queues a message in the caller's transaction. A non-null {@code dedupeKey} is sent at most once
     * (for example one low-balance alert per customer per day). An e-mail is sent in the Golden Cement
     * design, with its wording kept.
     */
    void queue(Message message);

    /**
     * Queues a designed e-mail: {@code templates/email/<template>.html} rendered with {@code model}, with
     * its attachments. Like {@link #queue(Message)}, it is sent at most once per {@code dedupeKey}, and a
     * problem building it never undoes the caller's work.
     */
    void queue(Email email);

    /**
     * Reads a bounce report that came back to a PMS sending address ("Undeliverable"): the e-mail it's about is marked
     * Bounced and the address is put aside. Returns BOUNCED, DELAYED, NONE or SEEN.
     */
    String bounceReport(String mailbox, String reportId, byte[] mime);

    record Message(String channel, String recipient, String subject, String body, String relatedType, UUID relatedId,
                   String dedupeKey) {

        public static Message email(String to, String subject, String body, String relatedType, UUID relatedId, String dedupeKey) {
            return new Message("EMAIL", to, subject, body, relatedType, relatedId, dedupeKey);
        }

        public static Message sms(String to, String body, String relatedType, UUID relatedId, String dedupeKey) {
            return new Message("SMS", to, null, body, relatedType, relatedId, dedupeKey);
        }
    }

    /**
     * A designed e-mail. The model may set {@code tone} (gold, green, warn or blue), {@code pill} (the label at the
     * top right), {@code preheader} (the line a phone shows under the subject), {@code audience} (customer, staff or
     * supplier: it picks the footer) and {@code account} (the customer or supplier's name, for the footer).
     */
    record Email(String to, String subject, String template, Map<String, Object> model, List<Attachment> attachments,
                 String relatedType, UUID relatedId, String dedupeKey) {

        public Email {
            model = model == null ? Map.of() : model;
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }
    }

    /** A stored document (fetched when the e-mail is sent, so it waits until the document exists) or the bytes themselves. */
    record Attachment(String filename, String docType, UUID subjectId, byte[] content, String contentType) {

        public static Attachment document(String docType, UUID subjectId, String filename) {
            return new Attachment(filename, docType, subjectId, null, "application/pdf");
        }

        public static Attachment pdf(String filename, byte[] content) {
            return new Attachment(filename, null, null, content, "application/pdf");
        }
    }
}
