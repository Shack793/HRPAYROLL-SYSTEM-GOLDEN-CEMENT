package com.pms.finance.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Render and store documents of record. */
public interface DocumentsApi {

    /**
     * Renders {@code template} with {@code model} to PDF and stores it. A document of record is
     * rendered once: asking again for the same type and subject returns the stored one unless
     * {@code newVersion} is set (for example after a GRA E-VAT signature arrives).
     */
    StoredDocument render(RenderRequest request);

    Optional<StoredDocument> latest(String docType, UUID subjectId);

    byte[] content(UUID documentId);

    /** Renders without storing (statements and previews). */
    byte[] preview(String template, Map<String, Object> model, String verifyToken);

    /** A PDF's first page drawn as a PNG at {@code dpi}, for showing a document inside a page (the app never frames a PDF). */
    byte[] pageImage(byte[] pdf, int dpi);

    record RenderRequest(String docType, UUID subjectId, String docNo, String template, Map<String, Object> model,
                         String verifyToken, UUID customerId, Verification verification, boolean newVersion) {
    }

    /** What the public check page shows: enough to confirm a printed copy matches the system. */
    record Verification(String docType, String docNo, LocalDate docDate, String partyName, BigDecimal amount,
                        String currency) {
    }

    record StoredDocument(UUID id, String docType, UUID subjectId, String docNo, int version, String sha256,
                          long size, UUID customerId, String verifyToken, OffsetDateTime createdAt) {
    }

    /** Implemented by modules that own documents, so the check page can show the current status. */
    interface StatusSource {

        boolean supports(String docType);

        Optional<String> status(String docType, UUID subjectId);

        default Optional<String> issuer(String docType, UUID subjectId) { return Optional.empty(); }
    }

    /**
     * Implemented by modules that own stored documents: prints one again from its record, as a new version, when the
     * document design changes (see DocumentService.LAYOUT). The earlier version stays, unchanged, for its recorded
     * fingerprint, and keeps its check code; the record's link moves to the new version. Never sends anything.
     */
    interface Reprinter {

        boolean reprints(String docType);

        void reprint(String docType, UUID subjectId);
    }

    /** Additional owner-module authorization for private documents within a shared customer account. */
    interface AccessSource {
        boolean supports(String docType);
        void requireRead(StoredDocument document);
    }
}
