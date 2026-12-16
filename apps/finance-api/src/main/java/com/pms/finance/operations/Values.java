// Plain checks on values people type or pick: one of a list, a whole number in range, a date or time in a window.
package com.pms.finance.operations;

import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Locale;

public final class Values {

    private Values() {
    }

    public static String oneOf(String value, Collection<String> allowed, String message) {
        String v = value == null ? null : value.strip().toUpperCase(Locale.ROOT);
        if (v == null || !allowed.contains(v)) {
            throw new BusinessRuleException("BAD_CHOICE", message);
        }
        return v;
    }

    public static String optionalOneOf(String value, Collection<String> allowed, String message) {
        return value == null || value.isBlank() ? null : oneOf(value, allowed, message);
    }

    public static int whole(Integer value, int min, int max, String message) {
        if (value == null || value < min || value > max) {
            throw new BusinessRuleException("BAD_NUMBER", message);
        }
        return value;
    }

    public static BigDecimal decimal(BigDecimal value, BigDecimal min, BigDecimal max, int scale, String message) {
        if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0 || value.stripTrailingZeros().scale() > scale) {
            throw new BusinessRuleException("BAD_NUMBER", message);
        }
        return value;
    }

    public static LocalDate day(LocalDate value, LocalDate earliest, LocalDate latest, String message) {
        if (value == null || value.isBefore(earliest) || value.isAfter(latest)) {
            throw new BusinessRuleException("BAD_DATE", message);
        }
        return value;
    }

    public static OffsetDateTime moment(OffsetDateTime value, OffsetDateTime earliest, OffsetDateTime latest, String message) {
        if (value == null || value.isBefore(earliest) || value.isAfter(latest)) {
            throw new BusinessRuleException("BAD_DATE", message);
        }
        return value;
    }
}
