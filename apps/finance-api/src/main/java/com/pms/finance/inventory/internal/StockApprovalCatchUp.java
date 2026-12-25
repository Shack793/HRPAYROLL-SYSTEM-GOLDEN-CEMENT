// At start-up, adjustments and counts still waiting from before finance and the general manager signed them are sent to them, as the people who asked.
package com.pms.finance.inventory.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class StockApprovalCatchUp {

    private final JdbcClient jdbc;
    private final StockControl control;
    private final TransactionTemplate tx;

    StockApprovalCatchUp(JdbcClient jdbc, StockControl control, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.control = control;
        this.tx = tx;
    }

    @EventListener(ApplicationReadyEvent.class)
    void send() {
        for (Map<String, Object> r : jdbc.sql("""
                SELECT id, requested_by AS who, requested_name AS name FROM inventory.adjustments WHERE status = 'PENDING' AND approval_id IS NULL
                """).query().listOfRows()) {
            as(r, () -> tx.executeWithoutResult(s -> {
                UUID id = (UUID) r.get("id");
                if (jdbc.sql("SELECT approval_id IS NULL FROM inventory.adjustments WHERE id = :id AND status = 'PENDING' FOR UPDATE SKIP LOCKED")
                        .param("id", id).query(Boolean.class).optional().orElse(false)) {
                    control.sendAdjustment(control.adjustment(id));
                }
            }));
        }
        for (Map<String, Object> r : jdbc.sql("""
                SELECT id, counted_by AS who, counted_name AS name FROM inventory.counts WHERE status = 'SUBMITTED' AND approval_id IS NULL
                """).query().listOfRows()) {
            as(r, () -> tx.executeWithoutResult(s -> {
                UUID id = (UUID) r.get("id");
                if (jdbc.sql("SELECT approval_id IS NULL FROM inventory.counts WHERE id = :id AND status = 'SUBMITTED' FOR UPDATE SKIP LOCKED")
                        .param("id", id).query(Boolean.class).optional().orElse(false)) {
                    control.sendCount(control.count(id));
                }
            }));
        }
    }

    private static void as(Map<String, Object> r, Runnable work) {
        String who = (String) r.get("who");
        CurrentUser person = new CurrentUser(who, who, (String) r.get("name"), null, Set.of(), Set.of(), Set.of(), null, "catch-up", "1", false);
        CurrentUserProvider.runAs(person, () -> {
            work.run();
            return null;
        });
    }
}
