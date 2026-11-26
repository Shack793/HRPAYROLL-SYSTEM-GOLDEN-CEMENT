package com.pms.finance.pricing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.pms.finance.pricing.PricingApi.TaxResult;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class TaxCalculatorTest {

    static final List<TaxCalculator.Component> STD = List.of(
            new TaxCalculator.Component("NHIL", new BigDecimal("2.5"), false, "nhil_output", "nhil_input"),
            new TaxCalculator.Component("GETFund", new BigDecimal("2.5"), false, "getfund_output", "getfund_input"),
            new TaxCalculator.Component("VAT", new BigDecimal("15"), false, "vat_output", "vat_input"));

    static final List<TaxCalculator.Component> STD_2025 = List.of(
            new TaxCalculator.Component("NHIL", new BigDecimal("2.5"), false, "nhil_output", "nhil_input"),
            new TaxCalculator.Component("GETFund", new BigDecimal("2.5"), false, "getfund_output", "getfund_input"),
            new TaxCalculator.Component("COVID-19", new BigDecimal("1"), false, "covid_output", null),
            new TaxCalculator.Component("VAT", new BigDecimal("15"), true, "vat_output", "vat_input"));

    @Test
    void vatAct2025ChargesLeviesAndVatOnTheSameBase() {
        TaxResult r = TaxCalculator.compute("STD", new BigDecimal("1000.00"), STD);
        assertThat(r.lines()).extracting(l -> l.amount().toPlainString()).containsExactly("25.00", "25.00", "150.00");
        assertThat(r.totalTax()).isEqualByComparingTo("200.00");
        assertThat(r.gross()).isEqualByComparingTo("1200.00");
    }

    @Test
    void before2026VatWasChargedOnValuePlusLevies() {
        TaxResult r = TaxCalculator.compute("STD_2025", new BigDecimal("1000.00"), STD_2025);
        assertThat(r.lines().getLast().base()).isEqualByComparingTo("1060.00");
        assertThat(r.lines().getLast().amount()).isEqualByComparingTo("159.00");
        assertThat(r.totalTax()).isEqualByComparingTo("219.00");
    }

    @Test
    void eachComponentRoundsHalfUpToPesewas() {
        TaxResult r = TaxCalculator.compute("STD", new BigDecimal("72.30"), STD);
        assertThat(r.lines()).extracting(l -> l.amount().toPlainString()).containsExactly("1.81", "1.81", "10.85");
        assertThat(r.totalTax()).isEqualByComparingTo("14.47");
    }

    @Test
    void exemptHasNoTax() {
        assertThat(TaxCalculator.compute("EXEMPT", new BigDecimal("500"), List.of()).totalTax()).isEqualByComparingTo("0");
    }
}
