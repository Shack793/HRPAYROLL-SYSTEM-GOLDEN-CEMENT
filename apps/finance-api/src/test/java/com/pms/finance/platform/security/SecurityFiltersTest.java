package com.pms.finance.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.error.ApiExceptionHandlerAccess;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Rate limits, the staff second-factor rule and what errors are allowed to say. */
class SecurityFiltersTest {

    @Test
    void addressesAreLimitedPerMinuteAndToldWhenToComeBack() throws Exception {
        AtomicLong now = new AtomicLong(1_795_600_000_000L);
        RateLimitFilter filter = new RateLimitFilter(new FinanceProperties.RateLimit(true, 600, 1200, 3, 1024), now::get);
        for (int i = 0; i < 3; i++) {
            assertThat(call(filter, "203.0.113.7").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse refused = call(filter, "203.0.113.7");
        assertThat(refused.getStatus()).isEqualTo(429);
        assertThat(refused.getHeader("Retry-After")).isNotBlank();
        assertThat(refused.getContentAsString()).contains("\"code\":\"RATE_LIMITED\"");
        assertThat(call(filter, "198.51.100.2").getStatus()).as("another address has its own allowance").isEqualTo(200);
        now.addAndGet(60_000);
        assertThat(call(filter, "203.0.113.7").getStatus()).as("a new minute").isEqualTo(200);
    }

    @Test
    void oversizedJsonIsRefusedBeforeItIsRead() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new FinanceProperties.RateLimit(true, 600, 1200, 60, 1024), System::currentTimeMillis);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/receipts");
        request.setContentType("application/json");
        request.setContent(new byte[2048]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(413);
    }

    @Test
    void staffNeedASecondFactorButCustomersAndServicesDoNot() {
        assertThat(MfaEnforcementFilter.needsSecondFactor(user(Set.of(Roles.CASHIER), "1", false), "2")).isTrue();
        assertThat(MfaEnforcementFilter.needsSecondFactor(user(Set.of(Roles.CASHIER), "2", false), "2")).isFalse();
        assertThat(MfaEnforcementFilter.needsSecondFactor(user(Set.of(Roles.CUSTOMER), "1", false), "2")).isFalse();
        assertThat(MfaEnforcementFilter.needsSecondFactor(user(Set.of(), "1", true), "2")).isFalse();
    }

    @Test
    void databaseDetailStaysInTheLogButTriggerWordingIsShown() {
        ProblemDetail constraint = ApiExceptionHandlerAccess.database(new DataIntegrityViolationException("x",
                new SQLException("ERROR: null value in column \"amount\" of relation \"invoice_lines\" violates not-null constraint", "23502")));
        assertThat(constraint.getDetail()).doesNotContain("invoice_lines").contains("data rules");
        ProblemDetail trigger = ApiExceptionHandlerAccess.database(new DataIntegrityViolationException("x",
                new SQLException("ERROR: The month 2026-10 is closed; post in an open month", "P0001")));
        assertThat(trigger.getDetail()).isEqualTo("The month 2026-10 is closed; post in an open month");
        ProblemDetail unexpected = ApiExceptionHandlerAccess.unexpected(new IllegalStateException("secret internals at com.pms.Foo"));
        assertThat(unexpected.getStatus()).isEqualTo(500);
        assertThat(unexpected.getDetail()).doesNotContain("secret");
    }

    private static MockHttpServletResponse call(RateLimitFilter filter, String address) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public/verify/abc");
        request.setRemoteAddr(address);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    private static CurrentUser user(Set<String> roles, String acr, boolean service) {
        return new CurrentUser("u", "u", "U", null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "finance-web", acr, service);
    }
}
