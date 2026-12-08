package com.pms.finance.staff.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Temporary passwords that satisfy the realm policy (12+ characters with upper and lower case, a digit
 * and a symbol). Characters that are easy to misread aloud or on paper (0 O o, 1 l I) are left out,
 * because these are read out or handed over once and changed at first sign-in.
 */
final class Passwords {

    private static final String UPPER = "ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghjkmnpqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SYMBOLS = "!@#$%*?+=";
    private static final String ALL = UPPER + LOWER + DIGITS + SYMBOLS;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Passwords() {
    }

    static String temporary() {
        return temporary(16);
    }

    static String temporary(int length) {
        List<Character> chars = new ArrayList<>(length);
        chars.add(pick(UPPER));
        chars.add(pick(LOWER));
        chars.add(pick(DIGITS));
        chars.add(pick(SYMBOLS));
        while (chars.size() < length) {
            chars.add(pick(ALL));
        }
        Collections.shuffle(chars, RANDOM);
        StringBuilder out = new StringBuilder(length);
        chars.forEach(out::append);
        return out.toString();
    }

    /**
     * The realm's password rules, checked here first so people get a plain answer. Keycloak still enforces
     * the whole policy, including the blocklist and password history.
     */
    static void requireStrong(String password, String username) {
        String pw = password == null ? "" : password;
        List<String> missing = new ArrayList<>();
        if (pw.length() < 12) {
            missing.add("at least 12 characters");
        }
        if (pw.chars().noneMatch(Character::isUpperCase)) {
            missing.add("a capital letter");
        }
        if (pw.chars().noneMatch(Character::isLowerCase)) {
            missing.add("a small letter");
        }
        if (pw.chars().noneMatch(Character::isDigit)) {
            missing.add("a number");
        }
        if (pw.chars().allMatch(ch -> Character.isLetterOrDigit(ch))) {
            missing.add("a symbol such as ! @ # or ?");
        }
        if (!missing.isEmpty()) {
            throw new BusinessRuleException("PASSWORD_WEAK", "The password needs " + String.join(", ", missing) + ".");
        }
        if (pw.length() > 64) {
            throw new BusinessRuleException("PASSWORD_WEAK", "The password can be at most 64 characters.");
        }
        if (username != null && pw.toLowerCase(Locale.ROOT).equals(username.toLowerCase(Locale.ROOT))) {
            throw new BusinessRuleException("PASSWORD_WEAK", "The password can't be the same as the email address.");
        }
    }

    private static char pick(String from) {
        return from.charAt(RANDOM.nextInt(from.length()));
    }
}
