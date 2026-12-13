package com.pms.finance.integration.internal;

import com.pms.finance.customers.CustomersApi;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.receivables.ReceivablesApi;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A payment confirmed by the Payments module becomes a receipt. If the payer named invoices, the
 * money is applied to those first (oldest first among them); anything left is held as credit.
 * The Payments module's payment id makes this idempotent.
 */
@Component
public class PaymentIntake {

    private final ReceivablesApi receivables;
    private final CustomersApi customers;
    private final JdbcClient jdbc;

    public PaymentIntake(ReceivablesApi receivables, CustomersApi customers, JdbcClient jdbc) {
        this.receivables = receivables;
        this.customers = customers;
        this.jdbc = jdbc;
    }

    @Transactional
    public ReceivablesApi.ReceiptResult handle(PaymentConfirmed p) {
        CustomersApi.CustomerView c = customers.findByReference(p.customerRef()).orElseThrow(() ->
                new BusinessRuleException("UNKNOWN_CUSTOMER", "Finance has no customer " + p.customerRef() + "."));
        List<ReceivablesApi.Allocation> split = null;
        if (p.invoiceNumbers() != null && !p.invoiceNumbers().isEmpty()) {
            split = new ArrayList<>();
            BigDecimal left = p.amount().add(p.whtAmount() == null ? BigDecimal.ZERO : p.whtAmount())
                    .add(p.vatWithheldAmount() == null ? BigDecimal.ZERO : p.vatWithheldAmount());
            List<Map<String, Object>> named = jdbc.sql("""
                    SELECT id, total - paid_total - credited_total - written_off_total AS balance FROM billing.invoices
                    WHERE customer_id = :c AND invoice_no IN (:nos) AND status IN ('ISSUED','PART_PAID') ORDER BY invoice_date, invoice_no
                    """).param("c", c.id()).param("nos", p.invoiceNumbers()).query().listOfRows();
            for (Map<String, Object> inv : named) {
                if (left.signum() <= 0) {
                    break;
                }
                BigDecimal take = left.min((BigDecimal) inv.get("balance"));
                split.add(new ReceivablesApi.Allocation((java.util.UUID) inv.get("id"), take));
                left = left.subtract(take);
            }
            if (split.isEmpty()) {
                split = null;
            }
        }
        return receivables.recordReceipt(new ReceivablesApi.RecordReceipt(c.id(), p.method(), p.amount(), p.whtAmount(),
                p.whtCertificateNo(), p.vatWithheldAmount(), p.vatWithholdingCertificateNo(), p.reference(), p.payerName(),
                p.paidAt(), p.paymentId(), split, null, p.note()));
    }

    /** The message the Payments module sends (REST body or RabbitMQ payload). */
    public record PaymentConfirmed(@NotBlank String paymentId, @NotBlank String customerRef, @NotBlank String method,
                                   @NotNull @Positive BigDecimal amount, String reference, String payerName,
                                   OffsetDateTime paidAt, List<String> invoiceNumbers, BigDecimal whtAmount,
                                   String whtCertificateNo, BigDecimal vatWithheldAmount,
                                   String vatWithholdingCertificateNo, String note) {
    }
}
