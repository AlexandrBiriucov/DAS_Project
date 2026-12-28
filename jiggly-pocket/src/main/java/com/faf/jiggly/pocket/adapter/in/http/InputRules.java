package com.faf.jiggly.pocket.adapter.in.http;

import java.util.regex.Pattern;

/**
 * Shared input rules for the HTTP adapter.
 *
 * <p>Control characters (U+0000–U+001F and U+007F: the NUL byte, newline, tab, escape, delete, ...) are never
 * valid in an email, a file name or a description. They are rejected with 400 before anything reaches the
 * database: Postgres refuses the NUL byte in text columns, which used to surface as a 500
 * (found by the OWASP ZAP active scan).
 * The same goes for half characters (a surrogate U+D800–U+DFFF alone, e.g. half of an emoji, which JSON can contain):
 * they are no valid text and would be stored as "?", so something else than what was sent. A complete emoji is one
 * character for these patterns and is fine.
 */
public final class InputRules {

    /** For {@code @Pattern}: the whole value contains no control character (an empty value is fine). */
    public static final String NO_CONTROL_CHARS = "[^\\x00-\\x1F\\x7F\\x{D800}-\\x{DFFF}]*";

    /** For {@code @Pattern}, the new name of a file: also no quote (see isUnsafeFileName), no / or \, not only dots. */
    public static final String FILE_NAME = "(?!\\.+$)[^\\x00-\\x1F\\x7F\\x{D800}-\\x{DFFF}\"/\\\\]*";

    /**
     * For {@code @Pattern}, the name of a folder: like a file name, and not only spaces of any kind (also unusual ones
     * that {@code @NotBlank} doesn't know).
     */
    static final String FOLDER_NAME = "(?=(?sU:.*\\S))" + FILE_NAME;

    private static final Pattern CONTROL_CHAR = Pattern.compile("[\\x00-\\x1F\\x7F\\x{D800}-\\x{DFFF}]");

    private InputRules() {
    }

    public static boolean hasControlChars(String value) {
        return value != null && CONTROL_CHAR.matcher(value).find();
    }

    /**
     * A file name (title) is rejected if it has a control character or a double quote. The quote is the
     * delimiter of {@code filename="..."} in multipart and Content-Disposition headers: a name with a quote
     * in it is a broken (or crafted) header, never a real file name a browser sends.
     */
    public static boolean isUnsafeFileName(String value) {
        return hasControlChars(value) || (value != null && value.indexOf('"') >= 0);
    }
}
