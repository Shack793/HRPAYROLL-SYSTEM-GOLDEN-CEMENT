package com.pms.finance.notifications.internal;

import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a bounce report ("Undeliverable", "Mail delivery failed"): who it failed for, and which of our e-mails it was.
 * Microsoft 365 and Postfix both send the standard delivery-status report (RFC 3464), with the original message or its
 * headers attached; the original carries our {@code X-PMS-Outbox} header.
 */
final class Bounces {

    /** One recipient in a report. A 5.x.x status is permanent (no such mailbox); 4.x.x is only delayed. */
    record Failure(String address, String status, String diagnostic, boolean permanent) {
    }

    record Report(List<Failure> failures, UUID outboxId) {
        boolean empty() {
            return failures.isEmpty() && outboxId == null;
        }
    }

    private static final Pattern OUTBOX = Pattern.compile("(?im)^X-PMS-Outbox:\\s*([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})");
    private static final Pattern STATUS = Pattern.compile("([245])\\.\\d{1,3}\\.\\d{1,3}");
    private static final int MAX_DEPTH = 6;

    private Bounces() {
    }

    /** From a mail system, or worded like a bounce: worth opening to read the report. */
    static boolean looksLikeBounce(String fromAddress, String subject) {
        String from = fromAddress == null ? "" : fromAddress.toLowerCase(Locale.ROOT);
        String s = subject == null ? "" : subject.toLowerCase(Locale.ROOT).strip();
        return from.startsWith("postmaster@") || from.startsWith("mailer-daemon@") || from.startsWith("microsoftexchange")
                || s.startsWith("undeliverable") || s.startsWith("undelivered mail") || s.startsWith("delivery status notification")
                || s.startsWith("mail delivery failed") || s.startsWith("returned mail") || s.startsWith("delivery has failed")
                || s.startsWith("failure notice") || s.startsWith("delivery failure");
    }

    static Report parse(byte[] raw) {
        List<Failure> failures = new ArrayList<>();
        UUID outbox = null;
        try {
            MimeMessage message = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
            Found found = new Found();
            walk(message, found, 0);
            failures.addAll(found.failures.values());
            outbox = found.outbox;
        } catch (Exception e) {
            // Not a readable MIME message: fall back to looking for our header below.
        }
        if (outbox == null) {
            outbox = outboxIn(new String(raw, StandardCharsets.ISO_8859_1));
        }
        return new Report(List.copyOf(failures), outbox);
    }

    private static final class Found {
        final Map<String, Failure> failures = new LinkedHashMap<>();
        UUID outbox;
    }

    private static void walk(Part part, Found found, int depth) throws Exception {
        if (depth > MAX_DEPTH) {
            return;
        }
        String type = part.getContentType() == null ? "" : part.getContentType().toLowerCase(Locale.ROOT);
        if (type.startsWith("message/delivery-status") || type.startsWith("message/global-delivery-status")) {
            deliveryStatus(text(part), found);
        } else if (type.startsWith("message/rfc822") || type.startsWith("message/global")) {
            Object content = part.getContent();
            if (content instanceof MimeMessage original) {
                String[] h = original.getHeader("X-PMS-Outbox");
                if (h != null && h.length > 0 && found.outbox == null) {
                    found.outbox = uuid(h[0].strip());
                }
            } else if (found.outbox == null) {
                found.outbox = outboxIn(text(part));
            }
        } else if (type.startsWith("text/rfc822-headers") || type.startsWith("message/global-headers")) {
            if (found.outbox == null) {
                found.outbox = outboxIn(text(part));
            }
        } else if (type.startsWith("multipart/")) {
            Object content = part.getContent();
            if (content instanceof Multipart mp) {
                for (int i = 0; i < mp.getCount(); i++) {
                    BodyPart child = mp.getBodyPart(i);
                    walk(child, found, depth + 1);
                }
            }
        }
    }

    /** The per-recipient blocks of a delivery-status report. */
    static void deliveryStatus(String text, Found found) {
        for (String block : text.replace("\r\n", "\n").split("\n\\s*\n")) {
            Map<String, String> fields = fields(block);
            String recipient = fields.getOrDefault("final-recipient", fields.get("original-recipient"));
            if (recipient == null) {
                continue;
            }
            String address = recipient.contains(";") ? recipient.substring(recipient.indexOf(';') + 1) : recipient;
            address = address.strip().replaceAll("^<|>$", "").toLowerCase(Locale.ROOT);
            if (address.isBlank() || !address.contains("@")) {
                continue;
            }
            String action = fields.getOrDefault("action", "").strip().toLowerCase(Locale.ROOT);
            Matcher m = STATUS.matcher(fields.getOrDefault("status", ""));
            String status = m.find() ? m.group() : ("failed".equals(action) ? "5.0.0" : "4.0.0");
            if ("delivered".equals(action) || "relayed".equals(action) || "expanded".equals(action) || status.startsWith("2")) {
                continue;
            }
            boolean permanent = status.startsWith("5") && !"delayed".equals(action);
            String diagnostic = fields.getOrDefault("diagnostic-code", "").replaceFirst("(?i)^smtp;\\s*", "").strip();
            if (diagnostic.length() > 240) {
                diagnostic = diagnostic.substring(0, 240) + "…";
            }
            found.failures.merge(address, new Failure(address, status, diagnostic, permanent),
                    (a, b) -> a.permanent() ? a : b);
        }
    }

    private static Map<String, String> fields(String block) {
        Map<String, String> fields = new LinkedHashMap<>();
        String last = null;
        for (String line : block.split("\n")) {
            if (!line.isEmpty() && Character.isWhitespace(line.charAt(0)) && last != null) {
                fields.merge(last, " " + line.strip(), String::concat);
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            last = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            fields.put(last, line.substring(colon + 1).strip());
        }
        return fields;
    }

    private static String text(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof String s) {
            return s;
        }
        try (InputStream in = part.getInputStream()) {
            return new String(in.readNBytes(256 * 1024), StandardCharsets.UTF_8);
        }
    }

    private static UUID outboxIn(String text) {
        Matcher m = OUTBOX.matcher(text == null ? "" : text);
        return m.find() ? uuid(m.group(1)) : null;
    }

    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
