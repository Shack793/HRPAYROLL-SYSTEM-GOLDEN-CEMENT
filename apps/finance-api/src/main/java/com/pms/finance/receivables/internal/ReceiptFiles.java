package com.pms.finance.receivables.internal;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.files.FileGuard;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Papers kept with a receipt: the withholding tax certificate a customer hands over when it withholds tax, a VAT
 * withholding certificate, or another supporting paper. Optional; a PDF or photo up to 3 MB. Shown in the receipt's
 * window in the reports.
 */
@Service
class ReceiptFiles {

    static final Set<String> KINDS = Set.of("WHT_CERTIFICATE", "VAT_CERTIFICATE", "OTHER");
    private static final long MAX_BYTES = 3L * 1024 * 1024;

    private final JdbcClient jdbc;
    private final AuditService audit;

    ReceiptFiles(JdbcClient jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    public Map<String, Object> add(UUID receiptId, String kind, String fileName, byte[] bytes) {
        String status = jdbc.sql("SELECT status FROM receivables.receipts WHERE id = :id FOR UPDATE").param("id", receiptId)
                .query(String.class).optional().orElseThrow(() -> NotFoundException.of("Receipt", receiptId));
        if ("REVERSED".equals(status)) {
            throw new BusinessRuleException("RECEIPT_REVERSED", "This receipt was reversed: keep the certificate with the receipt that replaced it.");
        }
        String k = kind == null || kind.isBlank() ? "WHT_CERTIFICATE" : kind.trim().toUpperCase();
        if (!KINDS.contains(k)) {
            throw new BusinessRuleException("FILE_KIND", "Attach a withholding tax certificate, a VAT certificate or another paper.");
        }
        FileGuard.check(fileName, bytes, Set.of("application/pdf", "image/jpeg", "image/png"), MAX_BYTES);
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        String name = fileName == null || fileName.isBlank() ? k.toLowerCase().replace('_', '-') : fileName.replaceAll("[^A-Za-z0-9._ -]", "_");
        jdbc.sql("""
                INSERT INTO receivables.receipt_files (id, receipt_id, kind, file_name, content_type, size_bytes, content, uploaded_by, uploaded_name)
                VALUES (:id, :r, :k, :name, :type, :size, :bytes, :by, :byName)
                """).param("id", id).param("r", receiptId).param("k", k).param("name", name).param("type", FileGuard.detect(bytes))
                .param("size", bytes.length).param("bytes", bytes).param("by", u.id()).param("byName", u.label()).update();
        audit.record("receipt.file_attached", "receipt", receiptId, null, Map.of("fileId", id, "kind", k, "file", name));
        return list(receiptId).stream().filter(f -> f.get("id").equals(id)).findFirst().orElseThrow();
    }

    public List<Map<String, Object>> list(UUID receiptId) {
        return jdbc.sql("""
                SELECT id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM receivables.receipt_files
                WHERE receipt_id = :r ORDER BY uploaded_at DESC, id DESC
                """).param("r", receiptId).query().listOfRows();
    }

    public Map<String, Object> file(UUID receiptId, UUID fileId) {
        return jdbc.sql("SELECT file_name, content_type, content FROM receivables.receipt_files WHERE receipt_id = :r AND id = :f")
                .param("r", receiptId).param("f", fileId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Receipt file", fileId));
    }

    @Transactional
    public void remove(UUID receiptId, UUID fileId) {
        int n = jdbc.sql("DELETE FROM receivables.receipt_files WHERE receipt_id = :r AND id = :f").param("r", receiptId).param("f", fileId).update();
        if (n == 0) {
            throw NotFoundException.of("Receipt file", fileId);
        }
        audit.record("receipt.file_removed", "receipt", receiptId, null, Map.of("fileId", fileId));
    }
}
