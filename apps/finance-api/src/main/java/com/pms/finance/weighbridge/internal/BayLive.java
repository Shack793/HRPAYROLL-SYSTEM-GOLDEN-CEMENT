package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.live.LiveAudience;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.sales.SalesEvents;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The loading bay's live feed: a truck the gate let in, and every loading slip that moves, reach the bay screens at
 * once, so a new arrival shows without waiting for the next refresh.
 */
@Component
class BayLive implements LiveAudience {

    static final String TAG = "loading-bay";

    /** A cement truck the gate let in on its slip. */
    record Arrived(UUID slipId, String slipNo, String vehicleReg) {
    }

    private final LiveHub live;

    BayLive(LiveHub live) {
        this.live = live;
    }

    @Override
    public Set<String> tags(CurrentUser user) {
        return user.has(Permission.FINISHED_GOODS_MANAGE) || user.has(Permission.WEIGHBRIDGE_RECORD) || user.has(Permission.OPERATIONS_OVERSIGHT)
                ? Set.of(TAG) : Set.of();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void arrived(Arrived e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "arrived");
        m.put("slipId", e.slipId().toString());
        m.put("slipNo", e.slipNo());
        m.put("vehicle", e.vehicleReg());
        send(m);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void slip(SalesEvents.LoadingSlipChanged e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "slip");
        m.put("slipId", e.slipId().toString());
        m.put("status", e.status());
        m.put("vehicle", e.vehicleReg());
        send(m);
    }

    private void send(Map<String, Object> m) {
        if (live.subscribers() == 0 || SeedFlag.active()) {
            return;
        }
        live.sendTo(Set.of(TAG), "bay", m);
    }
}
