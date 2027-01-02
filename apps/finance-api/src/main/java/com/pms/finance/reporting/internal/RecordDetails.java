package com.pms.finance.reporting.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Opens what a report row points at. A reference is {@code type:id}, for example {@code invoice:<uuid>},
 * {@code account:1100}, {@code collections-day:2027-01-02} or {@code check:tax:2200}; windows that cover a
 * period (a customer, a product, an account, a check) take it from the report they were opened from.
 */
@Service
class RecordDetails {

    private final SalesWindows sales;
    private final PayablesWindows payables;
    private final LedgerWindows ledger;

    RecordDetails(SalesWindows sales, PayablesWindows payables, LedgerWindows ledger) {
        this.sales = sales;
        this.payables = payables;
        this.ledger = ledger;
    }

    Detail open(String ref, WindowReads.Period period) {
        int colon = ref == null ? -1 : ref.indexOf(':');
        if (colon <= 0 || colon == ref.length() - 1) {
            throw new BusinessRuleException("BAD_REFERENCE", "That isn't a record reference.");
        }
        String type = ref.substring(0, colon);
        String id = ref.substring(colon + 1);
        try {
            return switch (type) {
                case "invoice" -> sales.invoice(UUID.fromString(id));
                case "credit-note" -> sales.creditNote(UUID.fromString(id));
                case "write-off" -> sales.writeOff(UUID.fromString(id));
                case "receipt" -> sales.receipt(UUID.fromString(id));
                case "customer" -> sales.customer(UUID.fromString(id), period);
                case "slip" -> sales.slip(UUID.fromString(id));
                case "billable" -> sales.billable(UUID.fromString(id));
                case "product" -> sales.product(id, period);
                case "collections-day" -> sales.collectionsDay(LocalDate.parse(id));
                case "tonnage-day" -> sales.tonnageDay(LocalDate.parse(id));
                case "bill" -> payables.bill(UUID.fromString(id));
                case "payment" -> payables.payment(UUID.fromString(id));
                case "advance" -> payables.advance(UUID.fromString(id));
                case "voucher" -> payables.voucher(UUID.fromString(id));
                case "grn" -> payables.grn(id);
                case "supplier" -> payables.supplier(UUID.fromString(id), period);
                case "account" -> ledger.account(id, period);
                case "journal" -> ledger.journal(UUID.fromString(id));
                case "check" -> ledger.check(id, period);
                case "earnings" -> ledger.earnings(period);
                default -> throw new BusinessRuleException("BAD_REFERENCE", "There's no window for " + type + ".");
            };
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new BusinessRuleException("BAD_REFERENCE", "That isn't a record reference.");
        }
    }
}
