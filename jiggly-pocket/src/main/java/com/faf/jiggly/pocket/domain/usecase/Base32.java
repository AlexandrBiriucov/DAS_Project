package com.faf.jiggly.pocket.domain.usecase;

import java.io.ByteArrayOutputStream;

/**
 * Base32 (RFC 4648, alphabet A–Z and 2–7, no padding): the format authenticator apps expect for TOTP secrets.
 * The JDK has Base64 but no Base32, and a 30-line codec is easier to review than an extra dependency.
 */
final class Base32 {

    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();

    private Base32() {
    }

    /** Encodes without '=' padding (a 20-byte TOTP secret gives exactly 32 characters). */
    static String encode(byte[] data) {
        var out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                out.append(ALPHABET[(buffer >> (bits - 5)) & 0x1F]);
                bits -= 5;
            }
        }
        if (bits > 0) {
            out.append(ALPHABET[(buffer << (5 - bits)) & 0x1F]);
        }
        return out.toString();
    }

    /** Strict decoder: uppercase alphabet only, '=' padding allowed only at the end. */
    static byte[] decode(String text) {
        var unpadded = text.replaceFirst("=+$", "");
        var out = new ByteArrayOutputStream(unpadded.length() * 5 / 8);
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < unpadded.length(); i++) {
            char c = unpadded.charAt(i);
            int value;
            if (c >= 'A' && c <= 'Z') {
                value = c - 'A';
            } else if (c >= '2' && c <= '7') {
                value = c - '2' + 26;
            } else {
                throw new IllegalArgumentException("Not a Base32 character at position " + i);
            }
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xFF);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }
}
