package com.pms.finance.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import com.pms.finance.platform.security.CurrentUser;
import java.util.Set;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AuditSearchIntegrationTest {
    @Autowired AuditService audit;

    @Test
    void auditorsCanFindAnActorByNameOrIdAndUsePlainLanguageActivities() {
        String id = UUID.randomUUID().toString();
        CurrentUser actor = new CurrentUser(id, "audit-search", "Audit search colleague", null,
                Set.of(), Set.of(), Set.of(), null, "test", "1", false);
        CurrentUserProvider.runAs(actor, () -> audit.record("credit.reservation_released", "reservation", id,
                Map.of("status", "ACTIVE"), Map.of("status", "RELEASED")));
        for (String query : new String[] { id, "Audit search colleague" }) {
            for (String action : new String[] { "credit.reservation_released", "Credit reservation released", "reservation" }) {
                var result = audit.search("reservation", id, query, action, null, null, 0, 25);
                assertThat(result.total()).isEqualTo(1);
                assertThat(result.items()).singleElement().satisfies(entry -> assertThat(entry.actorId()).isEqualTo(id));
            }
        }
        assertThat(audit.search("reservation", id, id, "invoice issued", null, null, 0, 25).total()).isZero();
    }
}
