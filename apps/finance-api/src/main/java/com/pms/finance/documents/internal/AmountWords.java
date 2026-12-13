package com.pms.finance.documents.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Cedi amounts in words, as Ghanaian receipts and invoices carry them under the figure: 150,060.50 is "One hundred and
 * fifty thousand and sixty Ghana cedis, fifty pesewas". Public methods are called from the document templates.
 */
public final class AmountWords {

    private static final String[] ONES = {"", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
    private static final String[] SCALES = {"", " thousand", " million", " billion", " trillion"};

    /** "One hundred and fifty thousand and sixty Ghana cedis only"; null for no amount. */
    public String ghs(BigDecimal amount) {
        if (amount == null) {
            return null;
        }
        BigDecimal a = amount.abs().setScale(2, RoundingMode.HALF_UP);
        long cedis = a.longValue();
        int pesewas = a.remainder(BigDecimal.ONE).movePointRight(2).intValue();
        StringBuilder out = new StringBuilder(amount.signum() < 0 ? "minus " : "");
        if (cedis > 0 || pesewas == 0) {
            out.append(whole(cedis)).append(cedis == 1 ? " Ghana cedi" : " Ghana cedis");
        }
        if (pesewas > 0) {
            out.append(cedis > 0 ? ", " : "").append(whole(pesewas)).append(pesewas == 1 ? " pesewa" : " pesewas");
        } else {
            out.append(" only");
        }
        return Character.toUpperCase(out.charAt(0)) + out.substring(1);
    }

    /** British style: "one thousand and five", "one hundred and fifty thousand and sixty", "one thousand, two hundred". */
    static String whole(long n) {
        if (n == 0) {
            return "zero";
        }
        java.util.List<String> groups = new java.util.ArrayList<>();
        int lowest = (int) (n % 1000);
        for (int scale = 0; n > 0; scale++, n /= 1000) {
            int group = (int) (n % 1000);
            if (group > 0) {
                groups.add(0, hundreds(group) + SCALES[scale]);
            }
        }
        if (groups.size() == 1) {
            return groups.get(0);
        }
        String head = String.join(", ", groups.subList(0, groups.size() - 1));
        return head + (lowest > 0 && lowest < 100 ? " and " : ", ") + groups.get(groups.size() - 1);
    }

    private static String hundreds(int n) {
        int h = n / 100, rest = n % 100;
        String tail = rest == 0 ? "" : rest < 20 ? ONES[rest] : TENS[rest / 10] + (rest % 10 > 0 ? "-" + ONES[rest % 10] : "");
        if (h == 0) {
            return tail;
        }
        return ONES[h] + " hundred" + (tail.isEmpty() ? "" : " and " + tail);
    }
}
