package com.pms.finance.platform;

import com.pms.finance.platform.error.BusinessRuleException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A Ghana Taxpayer Identification Number: an organisation's letter and ten digits (C0012345678) or a person's Ghana
 * Card number (GHA-123456789-0). Every distributor and customer registers with one, and it prints on their invoices.
 */
public final class Tin {

    private static final Pattern FORMAT = Pattern.compile("^([A-Z][0-9]{10}|GHA-[0-9]{9}-[0-9])$");
    private static final String EXAMPLE = "for example C0012345678 or the Ghana Card number GHA-123456789-0";

    private Tin() {
    }

    /** The TIN as issued, upper-cased; refused when missing or not in either format. */
    public static String required(String raw) {
        String tin = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (tin.isEmpty()) {
            throw new BusinessRuleException("TIN_REQUIRED", "Enter the TIN, " + EXAMPLE + ".");
        }
        if (!FORMAT.matcher(tin).matches()) {
            throw new BusinessRuleException("BAD_TIN", "Enter the TIN as issued, " + EXAMPLE + ".");
        }
        return tin;
    }
}
