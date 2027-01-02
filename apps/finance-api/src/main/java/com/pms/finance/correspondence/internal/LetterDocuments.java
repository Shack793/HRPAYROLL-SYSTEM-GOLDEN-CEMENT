// The letter as a one-page PDF on the company letterhead, drawn on demand (never stored).
package com.pms.finance.correspondence.internal;

import com.pms.finance.documents.DocumentsApi;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class LetterDocuments {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final Letters letters;
    private final LetterFiles files;
    private final DocumentsApi documents;

    LetterDocuments(Letters letters, LetterFiles files, DocumentsApi documents) {
        this.letters = letters;
        this.files = files;
        this.documents = documents;
    }

    @Transactional(readOnly = true)
    byte[] pdf(UUID id) {
        Letters.LetterView l = letters.requireRead(id);
        Map<String, Object> model = new LinkedHashMap<>();
        boolean incoming = "IN".equals(l.direction());
        model.put("title", incoming ? "Incoming letter" : "Outgoing letter");
        model.put("number", l.referenceNo());
        model.put("badge", statusWords(l.status()));
        model.put("badgeTone", statusTone(l.status()));
        Map<String, Object> letter = new LinkedHashMap<>();
        letter.put("referenceNo", l.referenceNo());
        letter.put("subject", l.subject());
        letter.put("category", l.category());
        letter.put("priority", priorityWords(l.priority()));
        letter.put("incoming", incoming);
        letter.put("correspondent", l.correspondent());
        letter.put("correspondentRef", l.correspondentRef());
        letter.put("recipientOrganisation", l.recipientOrganisation());
        letter.put("recipientAddress", l.recipientAddress());
        letter.put("attention", l.attention());
        letter.put("letterDate", DAY.format(l.letterDate()));
        letter.put("receivedOn", l.receivedOn() == null ? null : DAY.format(l.receivedOn()));
        letter.put("dueOn", l.dueOn() == null ? null : DAY.format(l.dueOn()));
        letter.put("signatory", l.signatory());
        letter.put("body", l.body());
        letter.put("notes", l.notes());
        letter.put("minuteNote", l.minuteNote());
        letter.put("minutedByName", l.minutedByName());
        letter.put("minutedAt", l.minutedAt() == null ? null : MOMENT.format(l.minutedAt()));
        letter.put("approvedByName", l.approvedByName());
        letter.put("approvalNote", l.approvalNote());
        letter.put("dispatchedAt", l.dispatchedAt() == null ? null : MOMENT.format(l.dispatchedAt()));
        letter.put("createdName", l.createdName());
        letter.put("recordedAt", MOMENT.format(l.createdAt()));
        model.put("letter", letter);
        List<Map<String, Object>> routes = new ArrayList<>();
        for (Letters.RouteView r : letters.routes(id)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("staffName", r.staffName());
            m.put("kind", r.kind());
            m.put("actionRequired", Letters.actionWords(r.actionRequired()));
            m.put("dueOn", r.dueOn() == null ? null : DAY.format(r.dueOn()));
            m.put("status", r.status().replace('_', ' '));
            m.put("instructions", r.instructions());
            routes.add(m);
        }
        model.put("routes", routes);
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Letters.EntryView e : letters.entries(id)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", MOMENT.format(e.at()));
            m.put("actorName", e.actorName());
            m.put("kind", entryWords(e.kind()));
            m.put("body", e.body());
            entries.add(m);
        }
        model.put("entries", entries);
        model.put("files", files.files(id));
        return documents.preview("correspondence-letter", model, null);
    }

    byte[] page(UUID id, int dpi) {
        return documents.pageImage(pdf(id), dpi);
    }

    static String statusWords(String status) {
        return switch (status) {
            case "RECEIVED" -> "Received";
            case "PENDING_GM_REVIEW" -> "Waiting for GM minute";
            case "RETURNED_TO_SECRETARY" -> "Returned to secretary";
            case "MINUTED" -> "Minuted";
            case "FORWARDED_FOR_ACTION" -> "Forwarded for action";
            case "FORWARDED_FOR_INFORMATION" -> "Forwarded for information";
            case "UNDER_REVIEW" -> "Under review";
            case "RESPONSE_SUBMITTED" -> "Response submitted";
            case "ACTION_COMPLETED" -> "Action completed";
            case "DRAFT" -> "Draft";
            case "PENDING_APPROVAL" -> "Waiting for approval";
            case "RETURNED" -> "Returned for changes";
            case "APPROVED" -> "Approved";
            case "DISPATCHED" -> "Dispatched";
            case "CLOSED" -> "Closed";
            default -> status;
        };
    }

    static String statusTone(String status) {
        return switch (status) {
            case "CLOSED", "ACTION_COMPLETED", "APPROVED", "DISPATCHED" -> "good";
            case "RETURNED_TO_SECRETARY", "RETURNED" -> "bad";
            case "PENDING_GM_REVIEW", "PENDING_APPROVAL", "UNDER_REVIEW", "RESPONSE_SUBMITTED" -> "warn";
            default -> "";
        };
    }

    private static String priorityWords(String priority) {
        return switch (priority) {
            case "URGENT" -> "Urgent";
            case "CONFIDENTIAL" -> "Confidential";
            default -> "Normal";
        };
    }

    private static String entryWords(String kind) {
        return switch (kind) {
            case "MINUTE" -> "GM minute";
            case "COMMENT" -> "Comment";
            case "RESPONSE" -> "Response";
            case "RETURN" -> "Returned to secretary";
            case "APPROVAL_RETURN" -> "Returned for changes";
            case "APPROVAL" -> "Approval";
            case "DISPATCH" -> "Dispatch";
            case "CLOSE" -> "Closed";
            default -> kind;
        };
    }
}
