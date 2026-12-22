package com.pms.finance.reporting.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read models use posted records, never generated or synthetic business figures. */
@Service
public class ExecutiveService {
    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final AuditService audit;
    private final SettingsService settings;
    public ExecutiveService(JdbcClient jdbc, FinanceClock clock, AuditService audit, SettingsService settings) {
        this.jdbc = jdbc; this.clock = clock; this.audit = audit; this.settings = settings;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> snapshot(LocalDate from, LocalDate to, int delay, int collection) {
        validate(from, to, delay, collection);
        LocalDate today = clock.today();
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("asAt", clock.now()); out.put("from", from); out.put("to", to); out.put("currency", "GHS");
        out.put("company", settings.text(SettingKey.COMPANY_NAME)); // the legal name from Settings, as on every document
        var totals = period(from, to);
        out.put("period", totals);
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        var previous = period(from.minusDays(days), from.minusDays(1));
        out.put("previous", previous);
        var balances = row("""
            SELECT (SELECT coalesce(sum(l.debit-l.credit),0) FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code=l.account_code
                      WHERE a.purpose IN ('cash','bank','momo_mtn','momo_telecel','momo_at') AND l.entry_date<=:today) AS cash,
              (SELECT coalesce(sum(total-paid_total-credited_total-written_off_total),0) FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE')) AS receivables,
              (SELECT coalesce(sum(total-paid_total-credited_total-written_off_total),0) FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE') AND due_date<:today) AS overdue,
              (SELECT coalesce(sum(estimated_total),0) FROM billing.billable_items WHERE status IN ('UNBILLED','ON_DRAFT')) AS unbilled,
              (SELECT coalesce(sum((total-paid_total-credited_total)*fx_rate),0) FROM payables.bills WHERE status IN ('POSTED','PART_PAID')) AS payables
            """, Map.of("today",today));
        out.put("balances", balances);
        var target = row("""
            SELECT b.name, coalesce(sum(l.amount),0) AS sales, b.approved_at
            FROM budgets.budgets b JOIN budgets.lines l ON l.budget_id=b.id JOIN ledger.accounts a ON a.code=l.account_code
            WHERE b.id=(SELECT id FROM budgets.budgets WHERE status='APPROVED' AND fiscal_year=:year ORDER BY version DESC LIMIT 1)
              AND a.purpose IN ('sales_bagged','sales_bulk','haulage_income') AND l.period=:period
            GROUP BY b.name,b.approved_at
            """, Map.of("year",to.getYear(),"period",to.toString().substring(0,7)), true);
        out.put("target", target);
        out.put("targetApplies", from.equals(to.withDayOfMonth(1)) && from.getMonth().equals(to.getMonth()));
        out.put("forecast", forecast(today, decimal(balances,"cash"), delay, collection));
        out.put("customers", customers(from,to));
        out.put("exceptions", exceptions());
        out.put("exceptionCounts", row("""
            SELECT (SELECT count(*) FROM billing.billable_items WHERE status='UNBILLED') AS unbilled,
              (SELECT count(*) FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND due_date<:today) AS overdue,
              (SELECT count(*) FROM banking.statement_lines WHERE status IN ('UNMATCHED','SUGGESTED') AND direction='IN') AS banking,
              (SELECT count(*) FROM collections.promises WHERE status='BROKEN' OR (status='OPEN' AND promised_date<:today)) AS promises,
              (SELECT count(*) FROM billing.billable_items WHERE unit_price_override IS NOT NULL AND status<>'CANCELLED') AS overrides
            """,Map.of("today",today)));
        out.put("briefing", briefing(totals, balances, previous));
        return out;
    }

    private Map<String,Object> period(LocalDate from, LocalDate to) {
        return row("""
            SELECT (SELECT coalesce(sum(l.credit-l.debit),0) FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code=l.account_code
               WHERE a.purpose IN ('sales_bagged','sales_bulk','haulage_income','sales_returns','volume_rebates') AND l.entry_date BETWEEN :f AND :t) AS revenue,
              (SELECT coalesce(sum(l.debit-l.credit),0) FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code=l.account_code
               WHERE a.purpose='cost_of_sales' AND l.entry_date BETWEEN :f AND :t) AS cogs,
              (SELECT coalesce(sum(amount),0) FROM receivables.receipts WHERE status='POSTED' AND (received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t) AS collected,
              (SELECT coalesce(sum(total),0) FROM billing.invoices WHERE status NOT IN ('DRAFT','DISCARDED','VOID') AND kind IN ('INVOICE','DEBIT_NOTE') AND invoice_date BETWEEN :f AND :t) AS invoiced,
              (SELECT coalesce(sum(total-paid_total-credited_total-written_off_total),0) FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE') AND invoice_date BETWEEN :f AND :t) AS outstanding,
              (SELECT coalesce(sum(b.tonnes),0) FROM billing.billable_items b JOIN pricing.products p ON p.sku=b.sku WHERE b.status<>'CANCELLED' AND p.category LIKE 'CEMENT%' AND b.delivery_date BETWEEN :f AND :t) AS tonnes,
              (SELECT count(DISTINCT source_ref) FROM billing.billable_items WHERE status<>'CANCELLED' AND delivery_date BETWEEN :f AND :t) AS deliveries,
              (SELECT coalesce(sum(estimated_total),0) FROM billing.billable_items WHERE status IN ('UNBILLED','ON_DRAFT') AND delivery_date BETWEEN :f AND :t) AS unbilled,
              (SELECT coalesce(sum(amount),0) FROM banking.statement_lines WHERE status='MATCHED' AND direction='IN' AND line_date BETWEEN :f AND :t) AS reconciled,
              (SELECT count(*) FROM billing.invoices i LEFT JOIN costing.cogs_postings c ON c.invoice_id=i.id
               WHERE i.kind='INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                 AND (c.invoice_id IS NULL OR c.missing_costs IS NOT NULL)) AS missing_costs
            """, Map.of("f",from,"t",to));
    }

    public List<Map<String,Object>> customers(LocalDate from, LocalDate to) {
        return jdbc.sql("""
            WITH m AS (SELECT l.customer_id,
                coalesce(sum(l.credit-l.debit) FILTER (WHERE a.purpose IN ('sales_bagged','sales_bulk','haulage_income','sales_returns','volume_rebates')),0) AS revenue,
                coalesce(sum(l.debit-l.credit) FILTER (WHERE a.purpose='cost_of_sales'),0) AS cogs
              FROM ledger.journal_lines l JOIN ledger.accounts a ON a.code=l.account_code
              WHERE l.entry_date BETWEEN :f AND :t AND l.customer_id IS NOT NULL GROUP BY l.customer_id),
            ar AS (SELECT customer_id,sum(total-paid_total-credited_total-written_off_total) AS owed,
                coalesce(sum(total-paid_total-credited_total-written_off_total) FILTER (WHERE due_date<:today),0) AS overdue
              FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE') GROUP BY customer_id),
            u AS (SELECT customer_id,sum(estimated_total) AS unbilled FROM billing.billable_items WHERE status IN ('UNBILLED','ON_DRAFT') GROUP BY customer_id),
            r AS (SELECT customer_id,sum(remaining) AS reserved FROM creditcontrol.reservations WHERE status='ACTIVE' AND expires_at>now() AND funding='CREDIT' GROUP BY customer_id),
            p AS (SELECT a.customer_id,round(sum(a.amount*((r.received_at AT TIME ZONE 'Africa/Accra')::date-i.invoice_date))/nullif(sum(a.amount),0),1) AS days_to_pay
              FROM receivables.allocations a JOIN receivables.receipts r ON r.id=a.receipt_id JOIN billing.invoices i ON i.id=a.invoice_id
              WHERE a.reversed_at IS NULL AND r.status='POSTED' AND a.kind='RECEIPT' GROUP BY a.customer_id),
            missing AS (SELECT i.customer_id,count(*) AS missing_costs FROM billing.invoices i LEFT JOIN costing.cogs_postings c ON c.invoice_id=i.id
              WHERE i.kind='INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND i.invoice_date BETWEEN :f AND :t
                AND (c.invoice_id IS NULL OR c.missing_costs IS NOT NULL) GROUP BY i.customer_id)
            SELECT c.id,c.code,c.name,c.credit_limit,coalesce(m.revenue,0) AS revenue,coalesce(m.cogs,0) AS cogs,
              coalesce(ar.owed,0) AS owed,coalesce(ar.overdue,0) AS overdue,
              coalesce(ar.owed,0)+coalesce(u.unbilled,0)+coalesce(r.reserved,0) AS exposure,p.days_to_pay,coalesce(missing.missing_costs,0) AS missing_costs
            FROM customers.customers c LEFT JOIN m ON m.customer_id=c.id LEFT JOIN ar ON ar.customer_id=c.id
              LEFT JOIN u ON u.customer_id=c.id LEFT JOIN r ON r.customer_id=c.id LEFT JOIN p ON p.customer_id=c.id LEFT JOIN missing ON missing.customer_id=c.id
            WHERE coalesce(m.revenue,0)<>0 OR coalesce(ar.owed,0)>0 OR coalesce(u.unbilled,0)>0
            ORDER BY coalesce(ar.owed,0)+coalesce(u.unbilled,0)+coalesce(r.reserved,0) DESC,c.id LIMIT 100
            """).params(Map.of("f",from,"t",to,"today",clock.today())).query().listOfRows();
    }

    public Map<String,Object> forecast(LocalDate today, BigDecimal opening, int delay, int collection) {
        List<Map<String,Object>> dueIn = jdbc.sql("""
            SELECT coalesce(due_date,:today) AS due,sum(total-paid_total-credited_total-written_off_total) AS amount
            FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE') GROUP BY 1
            """).param("today",today).query().listOfRows();
        List<Map<String,Object>> dueOut = jdbc.sql("SELECT due_date AS due,sum((total-paid_total-credited_total)*fx_rate) AS amount FROM payables.bills WHERE status IN ('POSTED','PART_PAID') GROUP BY due_date")
                .query().listOfRows();
        var weeks = forecastWeeks(today, opening, dueIn, dueOut, delay, collection);
        return Map.of("opening",opening,"weeks",weeks,"delayDays",delay,"collectionPercent",collection,
                "basis","Recorded open invoices and posted supplier bills only. No new sales, payroll, taxes or unrecorded expenses are modelled. Overdue balances fall in week one; delayed collections shift from that date. GHS cash, operating bank and MoMo ledger balances; excludes USD, uncleared cheques and card clearing.");
    }

    static List<Map<String,Object>> forecastWeeks(LocalDate today, BigDecimal opening, List<Map<String,Object>> dueIn,
                                                   List<Map<String,Object>> dueOut, int delay, int collection) {
        List<Map<String,Object>> weeks = new ArrayList<>(); BigDecimal closing=opening;
        for (int w=0;w<13;w++) {
            LocalDate start=today.plusDays(w*7L), end=start.plusDays(6);
            BigDecimal in=BigDecimal.ZERO,out=BigDecimal.ZERO;
            for(var row:dueIn) { LocalDate d=date(row.get("due")); if(d.isBefore(today))d=today; d=d.plusDays(delay);
                if(!d.isBefore(start)&&!d.isAfter(end))in=in.add(decimal(row,"amount").multiply(BigDecimal.valueOf(collection)).divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP)); }
            for(var row:dueOut) { LocalDate d=date(row.get("due")); if(d.isBefore(today))d=today;
                if(!d.isBefore(start)&&!d.isAfter(end))out=out.add(decimal(row,"amount")); }
            BigDecimal before=closing;closing=closing.add(in).subtract(out);
            weeks.add(Map.of("week",w+1,"start",start,"end",end,"opening",before,"inflow",in,"outflow",out,"closing",closing));
        }
        return weeks;
    }

    private List<Map<String,Object>> briefing(Map<String,Object> p,Map<String,Object> b,Map<String,Object> previous) {
        List<Map<String,Object>> items=new ArrayList<>();
        var change=decimal(p,"collected").subtract(decimal(previous,"collected"));
        items.add(Map.of("label","Cash collected","text","GHS "+moneyText(decimal(p,"collected"))+" collected, GHS "+moneyText(change.abs())+(change.signum()>=0?" more":" less")+" than the preceding equal-length period.","evidence","receipts"));
        items.add(Map.of("label","Collections priority","text","GHS "+moneyText(decimal(b,"overdue"))+" is overdue across currently open invoices.","evidence","overdue"));
        items.add(Map.of("label","Revenue waiting","text","GHS "+moneyText(decimal(b,"unbilled"))+" of estimated deliveries remains unbilled or on draft.","evidence","unbilled"));
        return items;
    }

    static final String ISSUES = """
      WITH issues AS (
        (SELECT 'overdue:'||i.id AS key,'Overdue invoice' AS category,'high' AS severity,i.id AS source_id,'overdue' AS evidence,
          i.invoice_no AS reference,c.name AS party,i.total-i.paid_total-i.credited_total-i.written_off_total AS amount,i.due_date AS since
          FROM billing.invoices i JOIN customers.customers c ON c.id=i.customer_id WHERE i.status IN ('ISSUED','PART_PAID') AND i.due_date<:today ORDER BY i.due_date LIMIT 40)
        UNION ALL (SELECT 'unbilled:'||b.id,'Unbilled delivery','medium',b.id,'unbilled',b.source_ref,c.name,coalesce(b.estimated_total,0),b.delivery_date
          FROM billing.billable_items b JOIN customers.customers c ON c.id=b.customer_id WHERE b.status='UNBILLED' ORDER BY b.delivery_date LIMIT 40)
        UNION ALL (SELECT 'banking:'||b.id,'Unmatched deposit','medium',b.id,'bank',coalesce(b.reference,'Bank deposit'),b.description,b.amount,b.line_date
          FROM banking.statement_lines b WHERE b.direction='IN' AND b.status IN ('UNMATCHED','SUGGESTED') ORDER BY b.line_date LIMIT 30)
        UNION ALL (SELECT 'promise:'||p.id,'Broken payment promise','high',p.id,'promises',c.code,c.name,p.amount,p.promised_date
          FROM collections.promises p JOIN customers.customers c ON c.id=p.customer_id WHERE p.status='BROKEN' OR (p.status='OPEN' AND p.promised_date<:today) ORDER BY p.promised_date LIMIT 30)
        UNION ALL (SELECT 'price:'||b.id,'Manual price override','medium',b.id,'dispatch',b.source_ref,c.name,coalesce(b.estimated_total,0),b.delivery_date
          FROM billing.billable_items b JOIN customers.customers c ON c.id=b.customer_id WHERE b.unit_price_override IS NOT NULL AND b.status<>'CANCELLED' ORDER BY b.delivery_date DESC LIMIT 20)
        UNION ALL (SELECT 'duplicate:'||min(r.id::text),'Repeated payment reference','high',min(r.id::text)::uuid,'receipts',r.reference,'Review repeated reference',sum(r.amount),min((r.received_at AT TIME ZONE 'Africa/Accra')::date)
          FROM receivables.receipts r WHERE r.status='POSTED' AND nullif(trim(r.reference),'') IS NOT NULL GROUP BY r.method,r.reference HAVING count(*)>1 LIMIT 20)
        UNION ALL (SELECT 'cost:'||i.id,'Missing production cost','medium',i.id,'invoices',i.invoice_no,c.name,i.subtotal,i.invoice_date
          FROM billing.invoices i JOIN customers.customers c ON c.id=i.customer_id LEFT JOIN costing.cogs_postings p ON p.invoice_id=i.id
          WHERE i.kind='INVOICE' AND i.status NOT IN ('DRAFT','DISCARDED','VOID') AND (p.invoice_id IS NULL OR p.missing_costs IS NOT NULL) ORDER BY i.invoice_date LIMIT 20)
      )
      SELECT i.*, greatest(0,:today-i.since) AS age_days,c.owner_id,c.owner_name,c.due_date,c.next_action,coalesce(c.status,'UNASSIGNED') AS workflow_status,c.updated_at
      FROM issues i LEFT JOIN platform.executive_cases c ON c.exception_key=i.key
      ORDER BY CASE i.severity WHEN 'high' THEN 0 ELSE 1 END,i.since,i.key
      """;
    public List<Map<String,Object>> exceptions() { return jdbc.sql(ISSUES).param("today",clock.today()).query().listOfRows(); }

    @Transactional
    public void takeOwnership(String key, LocalDate due, String next, String status) {
        if(key==null||key.length()>100||due==null||next==null||next.trim().length()<5||next.length()>500
                ||!Set.of("IN_PROGRESS","ACKNOWLEDGED").contains(status==null?"":status))
            throw new BusinessRuleException("BAD_CASE","Enter a due date, a next action (5–500 characters), and a valid review status.");
        if(exceptions().stream().noneMatch(r->key.equals(r.get("key"))))throw new BusinessRuleException("CASE_CLOSED","This exception is no longer in the active review queue. Refresh the cockpit.");
        var u=CurrentUserProvider.current();
        var before=jdbc.sql("SELECT * FROM platform.executive_cases WHERE exception_key=:key FOR UPDATE").param("key",key).query().listOfRows().stream().findFirst().orElse(null);
        jdbc.sql("""
            INSERT INTO platform.executive_cases(exception_key,owner_id,owner_name,due_date,next_action,status)
            VALUES(:key,:id,:name,:due,:next,:status) ON CONFLICT(exception_key) DO UPDATE SET owner_id=excluded.owner_id,
              owner_name=excluded.owner_name,due_date=excluded.due_date,next_action=excluded.next_action,status=excluded.status,updated_at=now()
            """).params(Map.of("key",key,"id",u.id(),"name",u.label(),"due",due,"next",next.trim(),"status",status)).update();
        audit.record("executive.exception_owned","executive_case",key,before,Map.of("owner",u.label(),"due",due,"nextAction",next.trim(),"status",status));
    }

    public List<Map<String,Object>> evidence(String kind, LocalDate from, LocalDate to) { return evidence(kind,from,to,null,null); }

    public List<Map<String,Object>> evidence(String kind, LocalDate from, LocalDate to, UUID customerId, UUID sourceId) {
        validate(from,to,0,100);
        String sql=switch(kind) {
            case "invoices", "overdue", "receivables" -> """
                SELECT i.id,i.invoice_no AS reference,i.invoice_date AS date,c.name AS party,
                  i.total-i.paid_total-i.credited_total-i.written_off_total AS outstanding,i.total AS amount,i.status
                FROM billing.invoices i JOIN customers.customers c ON c.id=i.customer_id
                WHERE i.kind IN ('INVOICE','DEBIT_NOTE') AND i.status NOT IN ('DRAFT','DISCARDED','VOID')
                """ + (kind.equals("overdue") ? " AND i.status IN ('ISSUED','PART_PAID') AND i.due_date<:today" : kind.equals("receivables") ? " AND i.status IN ('ISSUED','PART_PAID')" : " AND i.invoice_date BETWEEN :f AND :t") + " ORDER BY i.invoice_date DESC,i.id LIMIT 100";
            case "receipts" -> """
                SELECT r.id,r.receipt_no AS reference,(r.received_at AT TIME ZONE 'Africa/Accra')::date AS date,c.name AS party,r.amount,r.status
                FROM receivables.receipts r JOIN customers.customers c ON c.id=r.customer_id WHERE r.status='POSTED'
                  AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t ORDER BY r.received_at DESC,r.id LIMIT 100
                """;
            case "dispatch", "unbilled" -> """
                SELECT b.id,b.source_ref AS reference,b.delivery_date AS date,c.name AS party,b.estimated_total AS amount,b.status,b.vehicle,b.tonnes
                FROM billing.billable_items b JOIN customers.customers c ON c.id=b.customer_id WHERE b.status<>'CANCELLED'
                """ + (kind.equals("unbilled") ? " AND b.status IN ('UNBILLED','ON_DRAFT')" : " AND b.delivery_date BETWEEN :f AND :t") + " ORDER BY b.delivery_date DESC,b.id LIMIT 100";
            case "bank", "reconciled" -> """
                SELECT id,coalesce(reference,'Bank statement') AS reference,line_date AS date,description AS party,amount,status
                FROM banking.statement_lines WHERE direction='IN'
                """ + (kind.equals("bank") ? " AND status IN ('UNMATCHED','SUGGESTED')" : " AND status='MATCHED' AND line_date BETWEEN :f AND :t") + " ORDER BY line_date DESC,id LIMIT 100";
            case "promises" -> """
                SELECT p.id,c.code AS reference,p.promised_date AS date,c.name AS party,p.amount,p.status,p.note
                FROM collections.promises p JOIN customers.customers c ON c.id=p.customer_id
                WHERE (p.status='BROKEN' OR (p.status='OPEN' AND p.promised_date<:today)) ORDER BY p.promised_date,p.id LIMIT 100
                """;
            case "margin", "cash" -> """
                SELECT e.id,e.entry_no AS reference,l.entry_date AS date,a.name AS party,sum(l.debit) AS debit,sum(l.credit) AS credit,
                  sum(l.credit-l.debit) AS amount,'POSTED' AS status
                FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id=l.entry_id JOIN ledger.accounts a ON a.code=l.account_code
                WHERE l.entry_date BETWEEN :f AND :t
                """ + (kind.equals("margin") ? " AND a.purpose IN ('sales_bagged','sales_bulk','haulage_income','sales_returns','volume_rebates','cost_of_sales')" : " AND a.purpose IN ('cash','bank','momo_mtn','momo_telecel','momo_at')")
                + " GROUP BY e.id,e.entry_no,l.entry_date,a.name ORDER BY l.entry_date DESC,e.id LIMIT 100";
            default -> throw new BusinessRuleException("UNKNOWN_EVIDENCE","Choose dispatch, invoices, receipts, bank, overdue, unbilled, cash or margin.");
        };
        if(kind.equals("cash"))sql=sql.replace("sum(l.credit-l.debit) AS amount","sum(l.debit-l.credit) AS amount");
        if(customerId!=null) {
            if(!Set.of("invoices","overdue","receivables").contains(kind))throw new BusinessRuleException("BAD_CUSTOMER_FILTER","Customer evidence is available for invoices and overdue balances.");
            sql=sql.replace(" ORDER BY i.invoice_date", " AND i.customer_id=:customerId ORDER BY i.invoice_date");
        }
        if(sourceId!=null) {
            String idColumn=switch(kind) {case "invoices","overdue","receivables"->"i.id";case "receipts"->"r.id";case "dispatch","unbilled"->"b.id";case "promises"->"p.id";case "bank","reconciled"->"id";default->"e.id";};
            sql=sql.replace(" AND i.invoice_date BETWEEN :f AND :t", "").replace(" AND b.delivery_date BETWEEN :f AND :t", "")
                .replace("AND (r.received_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t", "");
            if(sql.contains(" GROUP BY ")) sql=sql.replace(" GROUP BY "," AND "+idColumn+"=:sourceId GROUP BY ");
            else sql=sql.replace(" ORDER BY "," AND "+idColumn+"=:sourceId ORDER BY ");
        }
        var query=jdbc.sql(sql);
        if(sourceId!=null)query.param("sourceId",sourceId);
        if(customerId!=null)query.param("customerId",customerId);
        if(sql.contains(":f"))query.param("f",from);
        if(sql.contains(":t")&&!sql.contains(":today"))query.param("t",to);
        if(sql.contains(":today"))query.param("today",clock.today());
        return query.query().listOfRows();
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> ask(String question, LocalDate from, LocalDate to, int delay, int collection) {
        if(question==null||question.isBlank()||question.length()>300)throw new BusinessRuleException("QUESTION_REQUIRED","Ask a question of up to 300 characters.");
        String q=question.toLowerCase(Locale.ROOT);var s=snapshot(from,to,delay,collection);
        @SuppressWarnings("unchecked") var p=(Map<String,Object>)s.get("period");
        @SuppressWarnings("unchecked") var b=(Map<String,Object>)s.get("balances");
        String answer,evidence;
        if(q.matches(".*(owe|owing|debtor|overdue|debt|exposure).*")){@SuppressWarnings("unchecked") var leaders=((List<Map<String,Object>>)s.get("customers")).stream().filter(c->decimal(c,"owed").signum()>0).sorted((a,c)->decimal(c,"owed").compareTo(decimal(a,"owed"))).limit(3).map(c->c.get("name")+" (GHS "+decimal(c,"owed")+")").toList();answer="Open distributor receivables are GHS "+decimal(b,"receivables")+", of which GHS "+decimal(b,"overdue")+" is overdue. Largest debtors in the ranked distributor sample: "+(leaders.isEmpty()?"none":String.join(", ",leaders))+".";evidence="receivables";}
        else if(q.matches(".*(unbilled|not billed|waiting.*invoic).*")){answer="Estimated deliveries worth GHS "+decimal(b,"unbilled")+" remain unbilled or on draft across the business.";evidence="unbilled";}
        else if(q.matches(".*(collect|receipt|payment received).*")){@SuppressWarnings("unchecked") var prev=(Map<String,Object>)s.get("previous");answer="Cash collected was GHS "+decimal(p,"collected")+" in this period, compared with GHS "+decimal(prev,"collected")+" in the preceding equal-length period. Open invoice and overdue evidence can help investigate the change; no cause is inferred automatically.";evidence="receipts";}
        else if(q.matches(".*(margin|profit|cost).*")){answer="Posted net revenue is GHS "+decimal(p,"revenue")+" and recorded cost of sales is GHS "+decimal(p,"cogs")+". Gross contribution is GHS "+decimal(p,"revenue").subtract(decimal(p,"cogs"))+". "+p.get("missing_costs")+" invoices have incomplete production costs; contribution is provisional when costs are incomplete.";evidence="margin";}
        else if(q.matches(".*(cash|liquid|forecast|outlook).*")){@SuppressWarnings("unchecked") var outlook=(Map<String,Object>)s.get("forecast");@SuppressWarnings("unchecked") var weeks=(List<Map<String,Object>>)outlook.get("weeks");var lowest=weeks.stream().map(w->decimal(w,"closing")).min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);answer="GHS cash, bank and MoMo ledger balances total GHS "+decimal(b,"cash")+" as of today. The model projects GHS "+decimal(weeks.getLast(),"closing")+" at week 13, with a lowest weekly closing balance of GHS "+lowest+". Assumptions: "+collection+"% collection of open balances, delayed "+delay+" days. Future sales and unrecorded obligations are excluded.";evidence="cash";}
        else if(q.matches(".*(sales|revenue|billed).*")){answer="Posted net revenue for this period is GHS "+decimal(p,"revenue")+". Gross issued invoices total GHS "+decimal(p,"invoiced")+"; tax-inclusive invoices differ from net ledger revenue.";evidence="invoices";}
        else if(q.matches(".*(dispatch|tonne|deliver|truck).*")){answer="Recorded dispatch is "+p.get("tonnes")+" tonnes across "+p.get("deliveries")+" delivery references in the selected period.";evidence="dispatch";}
        else return Map.of("supported",false,"answer","I can answer questions about sales, collections, overdue debt, dispatch, unbilled deliveries, gross contribution and cash outlook. Try one of the suggested questions.","asAt",s.get("asAt"),"from",from,"to",to);
        return Map.of("supported",true,"answer",answer,"evidence",evidence,"asAt",s.get("asAt"),"from",from,"to",to,"method","Calculated from recorded data; no external AI service.");
    }

    private Map<String,Object> row(String sql,Map<String,?> params) { return row(sql,params,false); }
    private Map<String,Object> row(String sql,Map<String,?> params,boolean optional) {
        var q=jdbc.sql(sql).params(params).query(); return optional?q.listOfRows().stream().findFirst().orElse(null):q.singleRow();
    }
    static String moneyText(BigDecimal value) { var f=java.text.NumberFormat.getNumberInstance(Locale.UK);f.setMinimumFractionDigits(2);f.setMaximumFractionDigits(2);return f.format(value); }
    static BigDecimal decimal(Map<String,Object> map,String key) { Object v=map.get(key);return v==null?BigDecimal.ZERO:new BigDecimal(v.toString()); }
    private static LocalDate date(Object v) { return v instanceof LocalDate d?d:LocalDate.parse(v.toString()); }
    public void validate(LocalDate from,LocalDate to,int delay,int collection) {
        if(from==null||to==null||from.isAfter(to)||to.isAfter(clock.today())||ChronoUnit.DAYS.between(from,to)>366)
            throw new BusinessRuleException("BAD_RANGE","Choose a reporting period of up to 367 days ending no later than today.");
        if(delay<0||delay>30||collection<20||collection>100)throw new BusinessRuleException("BAD_SCENARIO","Use a delay of 0–30 days and a collection assumption of 20–100%.");
    }
}
