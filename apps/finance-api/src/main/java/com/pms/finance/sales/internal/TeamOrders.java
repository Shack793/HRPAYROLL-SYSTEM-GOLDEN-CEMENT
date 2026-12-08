package com.pms.finance.sales.internal;

import com.pms.finance.platform.PageResult;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/portal/team/orders")
@PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
@Transactional(readOnly=true)
public class TeamOrders {
    private final JdbcClient jdbc;
    private final SalesAccess access;
    public TeamOrders(JdbcClient jdbc, SalesAccess access) {this.jdbc=jdbc;this.access=access;}
    private Map<String,Object> parameters() {
        access.requirePortal(Set.of("OWNER","BUYER","ACCOUNTS","VIEWER"),"view team orders");
        Map<String,Object> p=new HashMap<>();p.put("customer",access.portalCustomer());p.put("me",access.user().id());p.put("owner","OWNER".equals(access.portalAccess()));return p;
    }
    /** The owner sees everyone's portal orders; a retailer only their own. */
    private static final String SCOPE=" WHERE o.customer_id=:customer AND o.channel='PORTAL' AND (o.created_by=:me OR :owner)";
    @GetMapping
    public PageResult<Sales.OrderView> orders(@RequestParam(defaultValue="ALL") String status,@RequestParam(required=false) String creator,
                                              @RequestParam(required=false) String q,@RequestParam(defaultValue="0") int page,@RequestParam(required=false) Integer size) {
        var p=parameters();String where=SCOPE;
        if("ACTIVE".equals(status)) {where+=" AND o.status IN (:active)";p.put("active",Sales.ACTIVE);}
        else if(!"ALL".equals(status)) {where+=" AND o.status=:status";p.put("status",status);}
        if(creator!=null&&!creator.isBlank()) {where+=" AND o.created_by=:creator";p.put("creator","ME".equals(creator)?access.user().id():creator);}
        if(q!=null&&!q.isBlank()) {where+=" AND (o.order_no ILIKE :q OR o.created_name ILIKE :q)";p.put("q","%"+q.trim()+"%");}
        String sql=OrderService.SELECT+where;
        long total=jdbc.sql("SELECT count(*) FROM ("+sql+") x").params(p).query(Long.class).single();
        int limit=PageResult.limit(size);int index=Math.max(0,page);p.put("limit",limit);p.put("offset",(long)index*limit);
        var items=jdbc.sql(sql+" ORDER BY o.created_at DESC,o.id DESC LIMIT :limit OFFSET :offset").params(p).query(Sales.OrderView.class).list();
        return new PageResult<>(items,index,limit,total);
    }
    @GetMapping("/dashboard")
    public Map<String,Object> dashboard() {
        var p=parameters();var result=new LinkedHashMap<String,Object>();
        result.put("access",access.portalAccess());result.put("name",access.user().displayName());
        result.put("business",jdbc.sql("SELECT name FROM customers.customers WHERE id=:customer").params(p).query(String.class).single());
        result.put("mine",jdbc.sql("SELECT count(*) AS total,count(*) FILTER(WHERE o.status='DRAFT') AS drafts,count(*) FILTER(WHERE o.status IN ('SUBMITTED','RETURNED','CREDIT_HOLD','CONFIRMED','LOADING')) AS active,count(*) FILTER(WHERE o.status='DISPATCHED') AS dispatched FROM sales.orders o"+SCOPE+" AND o.created_by=:me").params(p).query().singleRow());
        result.put("recent",jdbc.sql(OrderService.SELECT+SCOPE+" AND o.created_by=:me ORDER BY o.created_at DESC,o.id DESC LIMIT 6").params(p).query(Sales.OrderView.class).list());
        String taskScope="ACCOUNTS".equals(access.portalAccess())?" AND o.status='CREDIT_HOLD'":" AND o.created_by=:me AND o.status IN ('DRAFT','RETURNED','CREDIT_HOLD','CONFIRMED','DISPATCHED')";
        result.put("tasks",jdbc.sql(OrderService.SELECT+SCOPE+taskScope+" ORDER BY o.updated_at DESC,o.id DESC LIMIT 8").params(p).query(Sales.OrderView.class).list());
        return result;
    }

    @GetMapping("/overview")
    public Map<String,Object> overview() {
        var p=parameters();var result=new LinkedHashMap<String,Object>();
        result.putAll(jdbc.sql("SELECT count(*) AS total,count(*) FILTER(WHERE o.status IN ('SUBMITTED','RETURNED','CREDIT_HOLD','CONFIRMED','LOADING')) AS active,count(*) FILTER(WHERE o.status IN ('DRAFT','RETURNED','CREDIT_HOLD')) AS attention,coalesce(sum(o.total) FILTER(WHERE o.status NOT IN ('DRAFT','CANCELLED','REJECTED')),0) AS value FROM sales.orders o"+SCOPE).params(p).query().singleRow());
        result.put("creators",jdbc.sql("SELECT o.created_by AS id,max(o.created_name) AS name,count(*) AS orders FROM sales.orders o"+SCOPE+" GROUP BY o.created_by ORDER BY name").params(p).query().listOfRows());
        return result;
    }
}
