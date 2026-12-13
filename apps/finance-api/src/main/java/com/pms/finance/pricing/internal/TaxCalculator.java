package com.pms.finance.pricing.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.pricing.PricingApi.TaxLine;
import com.pms.finance.pricing.PricingApi.TaxResult;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure tax arithmetic. A tax code is an ordered list of components. A plain component is a rate on
 * the net amount; a compound component is a rate on the net amount plus the components before it.
 *
 * <ul>
 *   <li>STD (VAT Act 2025, Act 1151, from 1 Jan 2026): NHIL 2.5%, GETFund 2.5%, VAT 15%, all on the
 *       net amount, 20% in total.</li>
 *   <li>STD_2025 (until 31 Dec 2025): NHIL 2.5%, GETFund 2.5%, COVID-19 levy 1% on the net amount, then
 *       VAT 15% compound on net plus levies, 21.9% in total.</li>
 * </ul>
 */
public final class TaxCalculator {

    private TaxCalculator() {
    }

    public record Component(String name, BigDecimal rate, boolean compound, String outputAccount, String inputAccount) {
    }

    public static TaxResult compute(String taxCode, BigDecimal net, List<Component> components) {
        BigDecimal base = Amounts.money(net);
        List<TaxLine> lines = new ArrayList<>();
        BigDecimal previous = Amounts.ZERO;
        for (Component c : components) {
            BigDecimal componentBase = c.compound() ? base.add(previous) : base;
            BigDecimal amount = Amounts.percentOf(componentBase, c.rate());
            lines.add(new TaxLine(c.name(), c.rate(), componentBase, amount, c.outputAccount(), c.inputAccount()));
            previous = previous.add(amount);
        }
        return new TaxResult(taxCode, base, lines, Amounts.money(previous));
    }
}
