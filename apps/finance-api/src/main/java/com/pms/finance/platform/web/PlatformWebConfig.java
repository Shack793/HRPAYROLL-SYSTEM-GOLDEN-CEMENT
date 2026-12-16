package com.pms.finance.platform.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Request ids, the OpenAPI description, and scheduled jobs (one instance at a time, via ShedLock). */
@Configuration
public class PlatformWebConfig {

    @Bean
    OpenAPI financeOpenApi() {
        return new OpenAPI()
                .info(new Info().title("Finance & Billing API").version("v1")
                        .description("Cement PMS finance service: billing, receivables, credit control, ledger, payables, "
                                + "costing and reporting. Amounts are strings in Ghana cedis (GHS) with two decimals."))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }

    @Configuration
    @EnableScheduling
    @EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
    @ConditionalOnProperty(name = "finance.jobs.enabled", havingValue = "true", matchIfMissing = true)
    static class Jobs {

        @Bean
        LockProvider lockProvider(DataSource dataSource) {
            return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                    .withJdbcTemplate(new JdbcTemplate(dataSource))
                    .withTableName("platform.shedlock")
                    .usingDbTime()
                    .build());
        }
    }

    /** Gives every request an id (from X-Request-Id or new), logged and stored with audit rows. */
    @Component
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class RequestIdFilter extends OncePerRequestFilter {

        private static final java.util.regex.Pattern REQUEST_ID = java.util.regex.Pattern.compile("^[A-Za-z0-9._:-]{8,64}$");

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String id = request.getHeader("X-Request-Id");
            if (id == null || !REQUEST_ID.matcher(id).matches()) {
                id = UUID.randomUUID().toString();
            }
            MDC.put("requestId", id);
            response.setHeader("X-Request-Id", id);
            try {
                chain.doFilter(request, response);
            } finally {
                MDC.remove("requestId");
            }
        }
    }
}
