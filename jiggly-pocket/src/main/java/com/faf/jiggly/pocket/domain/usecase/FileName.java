package com.faf.jiggly.pocket.domain.usecase;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A file keeps its ending for ever: it was checked against the real content at the upload (FileValidator), and a picture
 * called "report.pdf" would lie. So a user never chooses the ending when renaming, it's taken from the old name.
 */
public final class FileName {

    /** Same limit as documents.title varchar(255). */
    static final int MAX_LENGTH = 255;

    /** ".png", ".jpeg", ... "notes from 1.2 to 1.5 pm" has no ending: only letters and digits count, at most 10. */
    private static final Pattern ENDING = Pattern.compile("\\.[A-Za-z0-9]{1,10}$");

    private FileName() {
    }

    /** With the dot, or "" if there is none. */
    static String endingOf(String name) {
        var matcher = ENDING.matcher(name);
        return matcher.find() ? matcher.group() : "";
    }

    /**
     * The new full name: {@code wanted} plus the ending of {@code current}. "holiday" and "holiday.PNG" both become
     * "holiday.png" for a "photo.png", and "virus.pdf" becomes "virus.pdf.png".
     *
     * @throws InvalidNameException with a fixed text for the user
     */
    static String renamed(String current, String wanted) {
        var ending = endingOf(current);
        var name = wanted.strip();
        if (ending.isEmpty()) {
            if (!endingOf(name).isEmpty()) {
                throw new InvalidNameException("This file has no ending like .txt, so the new name can't have one either");
            }
        } else if (name.toLowerCase(Locale.ROOT).endsWith(ending.toLowerCase(Locale.ROOT))) {
            name = name.substring(0, name.length() - ending.length()).strip();   // was sent with it: don't add it twice
        }
        if (name.isEmpty()) {
            throw new InvalidNameException("Name is required");
        }
        if (name.length() + ending.length() > MAX_LENGTH) {
            throw new InvalidNameException("File name must be at most " + MAX_LENGTH + " characters");
        }
        return name + ending;
    }

    /** The new name can't be used. Fixed messages only, never the name. */
    public static class InvalidNameException extends RuntimeException {
        public InvalidNameException(String message) {
            super(message);
        }
    }
}
