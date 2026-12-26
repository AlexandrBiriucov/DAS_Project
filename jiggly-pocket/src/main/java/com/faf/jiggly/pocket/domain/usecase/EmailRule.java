package com.faf.jiggly.pocket.domain.usecase;

import java.util.regex.Pattern;

/**
 * Which email addresses a new account may have. Stricter than the official standard, which allows almost everything
 * inside quotes, also HTML. Only for new accounts: whoever has an odd address from before can still log in.
 */
public final class EmailRule {

    /**
     * Before the @: letters, digits and . _ % + - (no dot at the start, at the end or twice in a row), at most 64.
     * After it: a real domain, so at least one dot, no part starting or ending with "-", and only letters at the end.
     */
    public static final String PATTERN = "(?=[^@]{1,64}@)[A-Za-z0-9_%+-]+(?:\\.[A-Za-z0-9_%+-]+)*"
            + "@(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}";

    private static final Pattern COMPILED = Pattern.compile(PATTERN);

    private EmailRule() {
    }

    static boolean isValid(String email) {
        return COMPILED.matcher(email).matches();
    }
}
