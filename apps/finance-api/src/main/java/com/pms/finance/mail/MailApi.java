package com.pms.finance.mail;

/** What other modules may ask of staff mail: put a notice straight into a colleague's My MailBox inbox. */
public interface MailApi {

    /**
     * A message from the system (for example an eMeet invitation) into {@code to}'s inbox, opening their mailbox
     * if they have never used it. Delivered once per {@code key}: sending the same key again does nothing.
     */
    void notice(Recipient to, String from, String subject, String body, String key);

    /** A member of staff, as the sign-in service knows them. */
    record Recipient(String userId, String username, String name) {
    }
}
