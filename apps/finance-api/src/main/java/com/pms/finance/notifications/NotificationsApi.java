package com.pms.finance.notifications;

import java.util.UUID;

public interface NotificationsApi {

    /**
     * Queues a message in the caller's transaction. A non-null {@code dedupeKey} is sent at most once
     * (for example one low-balance alert per customer per day).
     */
    void queue(Message message);

    record Message(String channel, String recipient, String subject, String body, String relatedType, UUID relatedId,
                   String dedupeKey) {

        public static Message email(String to, String subject, String body, String relatedType, UUID relatedId, String dedupeKey) {
            return new Message("EMAIL", to, subject, body, relatedType, relatedId, dedupeKey);
        }

        public static Message sms(String to, String body, String relatedType, UUID relatedId, String dedupeKey) {
            return new Message("SMS", to, null, body, relatedType, relatedId, dedupeKey);
        }
    }
}
