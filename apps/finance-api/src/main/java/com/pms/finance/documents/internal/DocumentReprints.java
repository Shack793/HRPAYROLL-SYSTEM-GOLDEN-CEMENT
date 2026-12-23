package com.pms.finance.documents.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.audit.AuditService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Prints issued documents again in the current design ({@link DocumentService#layoutFor}), a batch at a time: each one's owning
 * module rebuilds it from its record as a new version. Documents already in the current design are left alone, so running it
 * again only picks up what is left. Types no module reprints (a distributor's own retailer documents) are left as they are.
 */
@Service
public class DocumentReprints {

    private static final Logger log = LoggerFactory.getLogger(DocumentReprints.class);

    private final JdbcClient jdbc;
    private final ObjectProvider<DocumentsApi.Reprinter> reprinters;
    private final AuditService audit;
    private final org.springframework.transaction.support.TransactionTemplate tx;
    /** Documents that could not be printed again since the server started: skipped so a batch never stalls on them. */
    private final Set<UUID> failed = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public DocumentReprints(JdbcClient jdbc, ObjectProvider<DocumentsApi.Reprinter> reprinters, AuditService audit,
                            org.springframework.transaction.support.TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.reprinters = reprinters;
        this.audit = audit;
        this.tx = tx;
    }

    public record Result(int reprinted, int failed, long remaining, Map<String, Integer> byType, List<String> problems) {
    }

    /** Up to {@code limit} documents printed again, oldest first; call again while {@code remaining} is above zero. */
    public synchronized Result run(int limit) {
        List<Map<String, Object>> due = jdbc.sql("""
                SELECT d.doc_type, d.subject_id, d.doc_no, d.layout FROM documents.documents d
                WHERE d.layout < :layout
                  AND NOT EXISTS (SELECT 1 FROM documents.documents n
                                  WHERE n.doc_type = d.doc_type AND n.subject_id = d.subject_id AND n.version > d.version)
                ORDER BY d.created_at, d.doc_no
                """).param("layout", DocumentService.newestLayout()).query().listOfRows().stream()
                .filter(r -> ((Number) r.get("layout")).intValue() < DocumentService.layoutFor((String) r.get("doc_type")))
                .toList();
        Map<String, Integer> byType = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        Set<String> unsupported = new HashSet<>();
        int done = 0;
        int bad = 0;
        for (Map<String, Object> row : due) {
            if (done + bad >= limit) {
                break;
            }
            String type = (String) row.get("doc_type");
            UUID subject = (UUID) row.get("subject_id");
            Optional<DocumentsApi.Reprinter> owner = owner(type);
            if (owner.isEmpty()) {
                unsupported.add(type);
                continue;
            }
            if (failed.contains(subject)) {
                continue;
            }
            try {
                owner.get().reprint(type, subject);
                byType.merge(type, 1, Integer::sum);
                done++;
            } catch (RuntimeException e) {
                failed.add(subject);
                bad++;
                problems.add(row.get("doc_no") + ": " + e.getMessage());
                log.warn("Could not print {} {} again: {}", type, row.get("doc_no"), e.getMessage());
            }
        }
        long remaining = due.stream().filter(r -> owner((String) r.get("doc_type")).isPresent())
                .filter(r -> !failed.contains((UUID) r.get("subject_id"))).count() - done;
        if (done > 0 || bad > 0) {
            long left = remaining;
            int failures = bad;
            tx.executeWithoutResult(t -> audit.record("documents.reprinted", "documents", null, null,
                    Map.of("layout", DocumentService.newestLayout(), "reprinted", byType, "failed", failures, "remaining", left)));
        }
        if (!unsupported.isEmpty()) {
            log.info("Documents of type {} are not printed again: no module reprints them", unsupported);
        }
        return new Result(done, bad, Math.max(0, remaining), byType, problems);
    }

    private Optional<DocumentsApi.Reprinter> owner(String type) {
        return reprinters.orderedStream().filter(r -> r.reprints(type)).findFirst();
    }
}
