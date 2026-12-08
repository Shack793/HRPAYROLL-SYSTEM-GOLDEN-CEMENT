package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.staff.StaffApi;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Team members added before retailers existed signed in with the distributor's role. This gives each of them the
 * retailer role instead (and signs them out, so it takes effect), then notes it on their team row. Runs shortly
 * after start and every ten minutes, so a sign-in service that was briefly unreachable is caught up later.
 */
@Component
public class RetailerSignIns {

    private static final Logger log = LoggerFactory.getLogger(RetailerSignIns.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Retailer sign-ins");

    private final JdbcClient jdbc;
    private final StaffApi staff;
    private final FinanceProperties properties;
    private final TransactionTemplate tx;

    RetailerSignIns(JdbcClient jdbc, StaffApi staff, FinanceProperties properties, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.staff = staff;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Once the current change commits (an owner making a co-owner a retailer), switches that person's sign-in straight
     * away, in its own transaction. If the sign-in service can't do it now, the ten-minute catch-up does.
     */
    void soon(String userId) {
        Runnable change = () -> {
            try {
                tx.execute(s -> {
                    staff.makeRetailer(userId);
                    jdbc.sql("UPDATE sales.distributor_users SET retailer_role_at = now() WHERE user_id = :u").param("u", userId).update();
                    return null;
                });
            } catch (RuntimeException e) {
                log.warn("Retailer sign-in for {} left to the catch-up job ({})", userId, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    change.run();
                }
            });
        } else {
            change.run();
        }
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 600_000)
    @SchedulerLock(name = "sales.retailer-sign-ins")
    void catchUp() {
        if (!properties.jobs().enabled()) {
            return;
        }
        int changed = run();
        if (changed > 0) {
            log.info("Gave {} distributor team member(s) the retailer sign-in role", changed);
        }
    }

    /** Converts the waiting sign-ins; returns how many changed. Stops at the first failure and tries again next run. */
    public int run() {
        List<String> waiting = jdbc.sql("""
                SELECT user_id FROM sales.distributor_users
                WHERE access <> 'OWNER' AND NOT primary_owner AND deleted_at IS NULL AND retailer_role_at IS NULL
                ORDER BY created_at LIMIT 200
                """).query(String.class).list();
        int changed = 0;
        for (String id : waiting) {
            try {
                Boolean done = CurrentUserProvider.runAs(ACTOR, () -> tx.execute(s -> {
                    boolean c = staff.makeRetailer(id);
                    jdbc.sql("UPDATE sales.distributor_users SET retailer_role_at = now() WHERE user_id = :u").param("u", id).update();
                    return c;
                }));
                if (Boolean.TRUE.equals(done)) {
                    changed++;
                }
            } catch (BusinessRuleException e) {
                if (!"NOT_DISTRIBUTOR_LOGIN".equals(e.code())) {
                    log.warn("Couldn't give {} the retailer role yet ({}); trying again later", id, e.getMessage());
                    break;
                }
                // a staff sign-in on a team row: nothing to change in the sign-in service
                jdbc.sql("UPDATE sales.distributor_users SET retailer_role_at = now() WHERE user_id = :u").param("u", id).update();
            } catch (RuntimeException e) {
                log.warn("Couldn't give {} the retailer role yet ({}); trying again later", id, e.getMessage());
                break;
            }
        }
        return changed;
    }
}
