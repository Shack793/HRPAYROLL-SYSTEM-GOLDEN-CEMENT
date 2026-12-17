package com.pms.finance.platform.audit;

import com.pms.finance.platform.Json;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The audit trail: who did what, from where, with the record before and after. Rows are
 * append-only and hash-chained by a database trigger (see V1__platform.sql), so a changed or
 * removed row breaks the chain and {@link #verify()} reports where.
 */
@Service
public class AuditService {

    private final JdbcClient jdbc;
    private final Json json;

    public AuditService(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Records an action inside the caller's transaction, so it commits or rolls back with the change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, Object before, Object after) {
        CurrentUser user = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO platform.audit_log (actor_id, actor_name, roles, client_id, action, entity_type, entity_id,
                                                before_state, after_state, ip, request_id)
                VALUES (:actorId, :actorName, :roles, :clientId, :action, :entityType, :entityId,
                        CAST(:before AS jsonb), CAST(:after AS jsonb), :ip, :requestId)
                """)
                .param("actorId", user.id())
                .param("actorName", user.label())
                .param("roles", String.join(",", user.roles()))
                .param("clientId", user.clientId())
                .param("action", action)
                .param("entityType", entityType)
                .param("entityId", entityId == null ? null : String.valueOf(entityId))
                .param("before", json.write(before))
                .param("after", json.write(after))
                .param("ip", clientIp())
                .param("requestId", MDC.get("requestId"))
                .update();
    }

    public PageResult<AuditEntry> search(String entityType, String entityId, String actor, String action,
                                         LocalDate from, LocalDate to, Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (entityType != null && !entityType.isBlank()) {
            where.append(" AND entity_type = ?");
            args.add(entityType);
        }
        if (entityId != null && !entityId.isBlank()) {
            where.append(" AND entity_id = ?");
            args.add(entityId);
        }
        if (actor != null && !actor.isBlank()) {
            where.append(" AND (actor_name ILIKE ? OR actor_id ILIKE ?)");
            args.add("%" + actor + "%");
            args.add("%" + actor + "%");
        }
        if (action != null && !action.isBlank()) {
            where.append(" AND position(lower(?) in lower(regexp_replace(action, '[._[:space:]]+', ' ', 'g'))) > 0");
            args.add(action.replaceAll("[._\\s]+", " ").trim());
        }
        if (from != null) {
            where.append(" AND at >= ?");
            args.add(from.atStartOfDay());
        }
        if (to != null) {
            where.append(" AND at < ?");
            args.add(to.plusDays(1).atStartOfDay());
        }
        long total = jdbc.sql("SELECT count(*) FROM platform.audit_log" + where).params(args).query(Long.class).single();
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PageResult.limit(size));
        pageArgs.add(PageResult.offset(page, size));
        List<AuditEntry> items = jdbc.sql("""
                SELECT id, at, actor_id, actor_name, roles, client_id, action, entity_type, entity_id,
                       before_state::text AS before_state, after_state::text AS after_state, ip, request_id, hash
                FROM platform.audit_log""" + where + " ORDER BY id DESC LIMIT ? OFFSET ?")
                .params(pageArgs)
                .query(AuditEntry.class)
                .list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    public PageResult<RequestEntry> searchRequests(String actor, String method, Integer status, String path,
                                                   LocalDate from, LocalDate to, Integer page, Integer size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (actor != null && !actor.isBlank()) {
            where.append(" AND actor_name ILIKE ?");
            args.add("%" + actor + "%");
        }
        if (method != null && !method.isBlank()) {
            where.append(" AND method = ?");
            args.add(method.toUpperCase());
        }
        if (status != null) {
            where.append(" AND status = ?");
            args.add(status);
        }
        if (path != null && !path.isBlank()) {
            where.append(" AND position(lower(?) in lower(path)) > 0");
            args.add(path);
        }
        if (from != null) {
            where.append(" AND at >= ?");
            args.add(from.atStartOfDay());
        }
        if (to != null) {
            where.append(" AND at < ?");
            args.add(to.plusDays(1).atStartOfDay());
        }
        long total = jdbc.sql("SELECT count(*) FROM platform.request_log" + where).params(args).query(Long.class).single();
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(PageResult.limit(size));
        pageArgs.add(PageResult.offset(page, size));
        List<RequestEntry> items = jdbc.sql("""
                SELECT id, at, actor_id, actor_name, roles, client_id, method, path, status, duration_ms, ip, user_agent, request_id
                FROM platform.request_log""" + where + " ORDER BY id DESC LIMIT ? OFFSET ?")
                .params(pageArgs)
                .query(RequestEntry.class)
                .list();
        return new PageResult<>(items, page == null ? 0 : page, PageResult.limit(size), total);
    }

    public List<AuditEntry> forEntity(String entityType, String entityId) {
        return jdbc.sql("""
                SELECT id, at, actor_id, actor_name, roles, client_id, action, entity_type, entity_id,
                       before_state::text AS before_state, after_state::text AS after_state, ip, request_id, hash
                FROM platform.audit_log WHERE entity_type = :type AND entity_id = :id ORDER BY id
                """).param("type", entityType).param("id", entityId).query(AuditEntry.class).list();
    }

    /** Re-computes the hash chain. Returns the first row id whose hash does not match, or null when intact. */
    public Map<String, Object> verify() {
        Long broken = jdbc.sql("SELECT platform.verify_audit_chain()").query(Long.class).optional().orElse(null);
        long rows = jdbc.sql("SELECT count(*) FROM platform.audit_log").query(Long.class).single();
        return broken == null
                ? Map.of("intact", true, "rows", rows)
                : Map.of("intact", false, "rows", rows, "firstBrokenId", broken);
    }

    private static String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        }
        return "internal";
    }

    public record AuditEntry(long id, OffsetDateTime at, String actorId, String actorName, String roles,
                             String clientId, String action, String entityType, String entityId,
                             String beforeState, String afterState, String ip, String requestId, String hash) {
    }

    public record RequestEntry(long id, OffsetDateTime at, String actorId, String actorName, String roles, String clientId,
                               String method, String path, int status, int durationMs, String ip, String userAgent,
                               String requestId) {
    }
}
