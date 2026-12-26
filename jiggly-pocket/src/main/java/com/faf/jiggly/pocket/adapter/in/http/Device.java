package com.faf.jiggly.pocket.adapter.in.http;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Browser and system of a login, only so that users recognize it in their list. Guessed from the User-Agent header,
 * which anyone can fake: never use it for a security decision. Only the fixed names below are ever stored or shown,
 * never the header itself.
 */
record Device(String browser, String system) {

    static final String UNKNOWN = "Unknown";

    /** The order matters: Edge and Opera also say "Chrome", Chrome also says "Safari". */
    private static final Map<String, String> BROWSERS = ordered(
            "Edg", "Edge", "OPR/", "Opera", "Firefox/", "Firefox", "FxiOS/", "Firefox", "CriOS/", "Chrome",
            "Chrome/", "Chrome", "Safari/", "Safari");

    /** Android also says "Linux", iPhones and iPads also say "Mac OS X". */
    private static final Map<String, String> SYSTEMS = ordered(
            "Android", "Android", "iPhone", "iOS", "iPad", "iOS", "Windows", "Windows", "Mac OS X", "macOS",
            "Linux", "Linux");

    static Device from(String userAgent) {
        return userAgent == null ? new Device(UNKNOWN, UNKNOWN)
                : new Device(firstMatch(BROWSERS, userAgent), firstMatch(SYSTEMS, userAgent));
    }

    private static String firstMatch(Map<String, String> names, String userAgent) {
        return names.entrySet().stream().filter(entry -> userAgent.contains(entry.getKey()))
                .map(Map.Entry::getValue).findFirst().orElse(UNKNOWN);
    }

    private static Map<String, String> ordered(String... keysAndNames) {
        var map = new LinkedHashMap<String, String>();
        for (int i = 0; i < keysAndNames.length; i += 2) {
            map.put(keysAndNames[i], keysAndNames[i + 1]);
        }
        return map;
    }
}
