package com.pms.finance.sales.internal;

import com.pms.finance.sales.SalesDirectory;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class SalesDirectoryAdapter implements SalesDirectory {

    private final JdbcClient jdbc;

    SalesDirectoryAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<OrderRef> order(UUID orderId) {
        return jdbc.sql("""
                        SELECT o.id, o.order_no, o.customer_id, c.name AS customer_name, o.status, o.created_by, o.created_name
                        FROM sales.orders o JOIN customers.customers c ON c.id = o.customer_id WHERE o.id = :id""")
                .param("id", orderId).query(OrderRef.class).optional();
    }

    @Override
    public Optional<Distributor> distributor(UUID customerId) {
        return jdbc.sql("SELECT id, code, name, phone FROM customers.customers WHERE id = :id")
                .param("id", customerId).query(Distributor.class).optional();
    }

    @Override
    public List<Distributor> distributors(String text, int limit) {
        String like = "%" + (text == null ? "" : text.strip().toLowerCase()) + "%";
        return jdbc.sql("""
                        SELECT id, code, name, phone FROM customers.customers
                        WHERE status = 'ACTIVE' AND (lower(name) LIKE :q OR lower(code) LIKE :q)
                        ORDER BY name LIMIT :limit""")
                .param("q", like).param("limit", Math.max(1, Math.min(limit, 50))).query(Distributor.class).list();
    }

    @Override
    public String portalAccess(String userId, UUID customerId, boolean retailerSignIn) {
        Optional<Boolean> active = jdbc.sql("SELECT active FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c")
                .param("u", userId).param("c", customerId).query(Boolean.class).optional();
        if (active.isPresent() && !active.get()) {
            return "NONE";
        }
        return jdbc.sql("SELECT access FROM sales.distributor_users WHERE user_id = :u AND customer_id = :c AND active")
                .param("u", userId).param("c", customerId).query(String.class).optional()
                .orElseGet(() -> inactiveElsewhere(userId) ? "NONE" : retailerSignIn ? "BUYER" : "OWNER");
    }

    private boolean inactiveElsewhere(String userId) {
        return jdbc.sql("SELECT count(*) FROM sales.distributor_users WHERE user_id = :u AND NOT active").param("u", userId)
                .query(Long.class).single() > 0;
    }

    @Override
    public List<Person> retailers(UUID customerId) {
        return jdbc.sql("""
                        SELECT user_id, name, email FROM sales.distributor_users
                        WHERE customer_id = :c AND active AND deleted_at IS NULL AND access = 'BUYER'
                        ORDER BY name""")
                .param("c", customerId).query(Person.class).list();
    }

    @Override
    public Optional<Person> retailer(UUID customerId, String userId) {
        return jdbc.sql("""
                        SELECT user_id, name, email FROM sales.distributor_users
                        WHERE customer_id = :c AND user_id = :u AND active AND deleted_at IS NULL AND access = 'BUYER'""")
                .param("c", customerId).param("u", userId).query(Person.class).optional();
    }
}
