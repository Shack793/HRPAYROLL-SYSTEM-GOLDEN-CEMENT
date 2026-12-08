package com.pms.finance.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BillingRulesTest {

    static BillingIntake.ItemRow item(String sourceRef, String orderRef, LocalDate day) {
        return new BillingIntake.ItemRow(UUID.randomUUID(), "inventory", "DELIVERY_NOTE", sourceRef, 1, day, UUID.randomUUID(),
                orderRef, "CEM", null, BigDecimal.TEN, "BAG", BigDecimal.ONE, null, null);
    }

    @Test
    void groupingFollowsTheCustomersPolicy() {
        LocalDate d = LocalDate.of(2026, 11, 24);
        assertThat(BillingRunService.groupKey("PER_DELIVERY", item("DN-1", "SO-9", d))).isEqualTo("DN:DN-1");
        assertThat(BillingRunService.groupKey("PER_ORDER", item("DN-1", "SO-9", d))).isEqualTo("SO:SO-9");
        assertThat(BillingRunService.groupKey("PER_ORDER", item("DN-1", null, d))).isEqualTo("DN:DN-1");
        assertThat(BillingRunService.groupKey("ORDER_ELSE_DAILY", item("DN-1", null, d))).isEqualTo("DAY:2026-11-24");
        assertThat(BillingRunService.groupKey("WEEKLY", item("DN-1", null, d))).isEqualTo("WEEK:2026-W48");
        assertThat(BillingRunService.groupKey("MONTHLY", item("DN-1", null, d))).isEqualTo("MONTH:2026-11");
    }

    @Test
    void statusFollowsWhatIsStillOwed() {
        BigDecimal total = new BigDecimal("1200.00");
        BigDecimal zero = BigDecimal.ZERO;
        assertThat(InvoiceService.statusFor(total, zero, zero, zero)).isEqualTo("ISSUED");
        assertThat(InvoiceService.statusFor(total, new BigDecimal("200"), zero, zero)).isEqualTo("PART_PAID");
        assertThat(InvoiceService.statusFor(total, new BigDecimal("1200"), zero, zero)).isEqualTo("PAID");
        assertThat(InvoiceService.statusFor(total, new BigDecimal("1000"), new BigDecimal("200"), zero)).isEqualTo("PAID");
        assertThat(InvoiceService.statusFor(total, zero, new BigDecimal("1200"), zero)).isEqualTo("CREDITED");
        assertThat(InvoiceService.statusFor(total, zero, zero, new BigDecimal("1200"))).isEqualTo("WRITTEN_OFF");
    }
}
