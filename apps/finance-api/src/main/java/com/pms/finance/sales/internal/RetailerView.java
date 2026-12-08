package com.pms.finance.sales.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractJacksonHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a retailer may see of the distributor's portal answers. One place, after every portal endpoint, so no screen
 * can forget it:
 * <ul>
 *   <li>never the distributor's account: credit messages, invoices, payment notices, reservations, the manager's checks,
 *       and notes about money;</li>
 *   <li>no prices or order values either, unless the distributor chose to show them.</li>
 * </ul>
 * The services already keep retailers to their own orders; this keeps the money off what they do see.
 */
@RestControllerAdvice
class RetailerView implements ResponseBodyAdvice<Object> {

    /** The distributor's account, never shown to a retailer. */
    static final Set<String> ACCOUNT = Set.of("creditReasons", "credit_reasons", "creditMessage", "credit_message", "reservationId",
            "reservation_id", "invoiceId", "invoice_id", "invoiceNo", "invoice_no", "fullyPaidAt", "fully_paid_at", "position",
            "receiptId", "receipt_id", "receiptNo", "receipt_no");
    /** Lists about the account's money: emptied. */
    static final Set<String> ACCOUNT_LISTS = Set.of("invoices", "notices", "checks");
    /** Prices and values (when written as text, as money is): hidden unless the distributor shows prices to retailers. */
    static final Set<String> PRICES = Set.of("unitPrice", "unit_price", "listPrice", "list_price", "net", "tax", "total", "priceList",
            "price_list", "priceListCode", "price_list_code", "value", "value_30d", "amount", "verifiedAmount", "verified_amount",
            "balance", "proformaDocId", "proforma_doc_id", "priceFixedAt", "price_fixed_at", "priceValidUntil", "price_valid_until");
    /** Notes written about money (credit holds, payments) say more about the account than a retailer should know. */
    static final Pattern MONEY_NOTE = Pattern.compile("(?i)(GHS|GH₵|₵|cedi|credit|deposit|balance|paid in|payment|invoice|overdue)");
    static final Set<String> NOTES = Set.of("note", "decisionNote", "decision_note", "checkNote", "check_note");

    private final SalesAccess access;
    private final ObjectMapper mapper;

    RetailerView(SalesAccess access, ObjectMapper mapper) {
        this.access = access;
        this.mapper = mapper;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return AbstractJacksonHttpMessageConverter.class.isAssignableFrom(converterType);
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request,
                                  ServerHttpResponse response) {
        if (body == null || !applies(request.getURI().getPath())) {
            return body;
        }
        if (!access.isPortal() || !access.isRetailer()) {
            return body;
        }
        JsonNode tree = mapper.valueToTree(body);
        scrub(tree, access.seesPrices());
        return tree;
    }

    static boolean applies(String path) {
        if (path == null || !path.startsWith("/api/v1/portal/")) return false;
        // These endpoints are the retailer's own purchases from their distributor. Their services scope every row
        // to the signed-in retailer; their invoice numbers, prices, payments and balances must remain visible.
        for (String own : List.of("retailer-billing", "retailer-orders", "shop", "retailer/home", "preferences")) {
            String prefix = "/api/v1/portal/" + own;
            if (path.equals(prefix) || path.startsWith(prefix + "/")) return false;
        }
        return true;
    }

    /** Hides the account (always) and prices (unless shown), at every depth. */
    static void scrub(JsonNode node, boolean prices) {
        if (node instanceof ObjectNode o) {
            List<String> keys = new ArrayList<>();
            for (Map.Entry<String, JsonNode> e : o.properties()) {
                keys.add(e.getKey());
            }
            for (String k : keys) {
                JsonNode v = o.get(k);
                // Money always travels as a string ("1240500.00"); a number under the same name is a count (a page's total).
                if (ACCOUNT.contains(k) || (!prices && PRICES.contains(k) && v != null && v.isString())) {
                    o.putNull(k);
                } else if (ACCOUNT_LISTS.contains(k) && v != null && v.isArray()) {
                    ((ArrayNode) v).removeAll();
                } else if (NOTES.contains(k) && v != null && v.isString() && MONEY_NOTE.matcher(v.stringValue()).find()) {
                    o.putNull(k);
                } else if (v != null && v.isContainer()) {
                    scrub(v, prices);
                }
            }
        } else if (node instanceof ArrayNode a) {
            for (JsonNode v : a) {
                scrub(v, prices);
            }
        }
    }
}
