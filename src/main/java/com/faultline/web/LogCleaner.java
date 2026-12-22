package com.faultline.web;

import java.util.regex.Pattern;

/** Hides common secrets in pasted text before it is saved or sent to the AI. It can't catch everything, so the page warns too. */
final class LogCleaner {
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]{1,64}@[\\w-]{1,63}(\\.[\\w-]{1,63})+");
    private static final Pattern NAMED_SECRET = Pattern.compile(
            "(?i)((?:password|passwd|pwd|secret|token|api[_-]?key|authorization)[\"']?\\s*[=:]\\s*[\"']?)(?:(?:bearer|basic)\\s+)?[^\\s\"',;&]+");
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[\\w.~+/=-]{8,}");

    private LogCleaner() {}

    static String clean(String text) {
        text = text.replace("\u0000", ""); // PostgreSQL can't store it
        text = NAMED_SECRET.matcher(text).replaceAll("$1[hidden]");
        text = BEARER.matcher(text).replaceAll("$1[hidden]");
        return EMAIL.matcher(text).replaceAll("[email]");
    }
}
