package com.pms.finance.platform;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Money arithmetic. Amounts are {@link BigDecimal} at two decimal places (Ghana cedis and
 * pesewas), rounded half-up, never floating point. Unit prices keep four places and quantities
 * three (kilograms to the gram, tonnes to the kilogram).
 */
public final class Amounts {

    public static final BigDecimal ZERO = new BigDecimal("0.00");
    public static final BigDecimal HUNDRED = new BigDecimal("100");

    private Amounts() {
    }

    public static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal money(String value) {
        if (value == null || value.isBlank()) {
            return ZERO;
        }
        return money(new BigDecimal(value.replace(",", "").trim()));
    }

    public static BigDecimal money(long wholeUnits) {
        return money(BigDecimal.valueOf(wholeUnits));
    }

    /** "4,450.00": an amount for people to read, thousands separated, to the pesewa. */
    public static String moneyText(BigDecimal value) {
        return new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.UK)).format(money(value));
    }

    /** "4,450" or "12.5": a quantity for people to read, thousands separated, without trailing zeros. */
    public static String quantityText(BigDecimal value) {
        return new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(Locale.UK)).format(value == null ? BigDecimal.ZERO : value);
    }

    public static BigDecimal unitPrice(BigDecimal value) {
        return value == null ? new BigDecimal("0.0000") : value.setScale(4, RoundingMode.HALF_UP);
    }

    public static BigDecimal quantity(BigDecimal value) {
        return value == null ? new BigDecimal("0.000") : value.setScale(3, RoundingMode.HALF_UP);
    }

    /** {@code base × rate%}, rounded half-up to pesewas. */
    public static BigDecimal percentOf(BigDecimal base, BigDecimal ratePercent) {
        return money(money(base).multiply(ratePercent).divide(HUNDRED, 10, RoundingMode.HALF_UP));
    }

    /** {@code quantity × unit price}, rounded half-up to pesewas. */
    public static BigDecimal extend(BigDecimal quantity, BigDecimal unitPrice) {
        return money(quantity.multiply(unitPrice));
    }

    /** {@code amount × part / whole}, rounded half-up: splits an amount in proportion. */
    public static BigDecimal prorate(BigDecimal amount, BigDecimal part, BigDecimal whole) {
        if (whole.signum() == 0) {
            return ZERO;
        }
        return money(amount.multiply(part).divide(whole, 10, RoundingMode.HALF_UP));
    }

    public static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    public static boolean isZero(BigDecimal value) {
        return value == null || value.signum() == 0;
    }

    public static BigDecimal nz(BigDecimal value) {
        return value == null ? ZERO : value;
    }

    public static BigDecimal min(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    public static BigDecimal max(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    public static BigDecimal sum(Collection<BigDecimal> values) {
        return money(values.stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    public static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> amount) {
        return money(items.stream().map(amount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    public static boolean same(BigDecimal a, BigDecimal b) {
        return money(a).compareTo(money(b)) == 0;
    }
}
