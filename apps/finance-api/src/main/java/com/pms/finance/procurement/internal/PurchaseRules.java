// The fixed lists procurement works with, the words shown for each status, and the SQL for what was accepted on a delivery.
package com.pms.finance.procurement.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PurchaseRules {

    record Category(String code, String label, String supplierCategory, List<String> receive) {
    }

    static final Map<String, String> DEPARTMENTS = departments();
    static final List<Category> CATEGORIES = List.of(
            new Category("RAW_MATERIALS", "Raw materials and additives", "RAW_MATERIAL", List.of("WEIGHBRIDGE", "STORE")),
            new Category("PACKAGING", "Packaging", "PACKAGING", List.of("STORE")),
            new Category("FUEL", "Fuel and lubricants", "ENERGY", List.of("STORE")),
            new Category("SPARES", "Spare and wear parts", "SPARES", List.of("STORE")),
            new Category("CONSUMABLES", "PPE, tools and consumables", "OTHER", List.of("STORE")),
            new Category("SERVICES", "Services and contractors", "SERVICES", List.of("SERVICE")),
            new Category("LOGISTICS", "Freight and logistics", "LOGISTICS", List.of("SERVICE")),
            new Category("CAPEX", "Equipment and projects", "OTHER", List.of("STORE", "SERVICE")));
    static final List<String> UNITS = List.of("TONNE", "BAG", "PIECE", "SET", "LITRE", "KG", "METRE", "BOX", "DRUM", "LOT", "JOB");
    static final List<String> CURRENCIES = List.of("GHS", "USD", "EUR");
    static final List<String> INCOTERMS = List.of("EXW", "FCA", "FOB", "CFR", "CIF", "DAP", "DDP");
    static final List<String> URGENCIES = List.of("NORMAL", "URGENT");
    static final List<String> SOURCES = List.of("STOCK_PLAN", "REORDER", "BREAKDOWN", "OTHER");
    static final List<String> FILE_SUBJECTS = List.of("REQUISITION", "QUOTE", "ORDER", "RECEIPT", "INVOICE", "SUPPLIER");
    static final List<String> FILE_KINDS = List.of("REGISTRATION", "TIN", "VAT", "CONTRACT", "INSURANCE", "OTHER");
    static final BigDecimal VAT_PCT = new BigDecimal("20");
    static final BigDecimal MAX_QUANTITY = new BigDecimal("1000000");
    static final BigDecimal MAX_PRICE = new BigDecimal("1000000000");
    static final String DEFAULT_SITE = "Golden Cement factory, Tsopoli";
    static final String GM = "general manager";

    static final Map<String, String> REQUISITION_WORDS = Map.of("SUBMITTED", "Waiting for the GM", "RETURNED", "Returned for changes",
            "APPROVED", "Approved: to buy", "ORDERED", "Ordered", "DONE", "Delivered", "REJECTED", "Rejected", "CANCELLED", "Cancelled");
    static final Map<String, String> QUOTE_REQUEST_WORDS = Map.of("OPEN", "Waiting for quotes", "AWARDED", "Awarded", "CANCELLED", "Cancelled");
    static final Map<String, String> QUOTE_WORDS = Map.of("REQUESTED", "Asked", "RECEIVED", "Quote in", "DECLINED", "Declined");
    static final Map<String, String> ORDER_WORDS = Map.of("AWAITING_APPROVAL", "Waiting for the GM", "APPROVED", "Approved: to issue", "ISSUED",
            "Issued", "PART_RECEIVED", "Part delivered", "RECEIVED", "Delivered", "CLOSED", "Closed", "REJECTED", "Rejected", "CANCELLED",
            "Cancelled");
    static final Map<String, String> BILL_WORDS = Map.of("DRAFT", "Draft", "PENDING_APPROVAL", "Pending approval", "POSTED", "Posted", "PART_PAID",
            "Part paid", "PAID", "Paid", "REJECTED", "Rejected", "VOID", "Void");

    static final String LAB_REJECTED = "(r.kind = 'WEIGHBRIDGE' AND EXISTS (SELECT 1 FROM quality.samples s WHERE s.ticket_id = r.ticket_id "
            + "AND s.stage = 'RAW_MATERIAL' AND s.status <> 'CANCELLED' AND s.decision = 'REJECTED'))";
    static final String REJECTED_QTY = "(CASE WHEN " + LAB_REJECTED + " THEN rl.received ELSE rl.rejected END)";
    static final String ACCEPTED_QTY = "(rl.received - " + REJECTED_QTY + ")";
    static final String OPEN_ORDER = "('AWAITING_APPROVAL','APPROVED','ISSUED','PART_RECEIVED')";

    private PurchaseRules() {
    }

    private static Map<String, String> departments() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("PRODUCTION", "Production");
        m.put("MAINTENANCE", "Maintenance");
        m.put("QUALITY", "Laboratory and quality");
        m.put("WAREHOUSE", "Stores and warehouse");
        m.put("WEIGHBRIDGE", "Weighbridge and gate");
        m.put("FLEET", "Fleet and transport");
        m.put("HSE", "Health and safety");
        m.put("SALES", "Sales and dispatch");
        m.put("FINANCE", "Finance");
        m.put("ADMIN", "Admin and HR");
        m.put("CORPORATE", "Corporate affairs");
        m.put("MANAGEMENT", "Management");
        return java.util.Collections.unmodifiableMap(m);
    }

    static Category category(String code) {
        return CATEGORIES.stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    static boolean isStaff(CurrentUser u) {
        return u.has(Permission.OPERATIONS_VIEW) || u.has(Permission.FINANCE_VIEW) || u.has(Permission.COMPLIANCE_VIEW) || u.has(Permission.PROCUREMENT_VIEW);
    }

    static boolean canReceiveInStore(CurrentUser u) {
        return u.has(Permission.RAW_MATERIALS_MANAGE) || u.has(Permission.WAREHOUSE_RECEIVE);
    }

    static String words(Map<String, String> words, String status) {
        return words.getOrDefault(status, status);
    }

    static String text(String value, int min, int max, String message) {
        String v = OperationsAccess.requiredText(value, max, message);
        if (v.length() < min) {
            throw new BusinessRuleException("TOO_SHORT", message);
        }
        return v;
    }
}
