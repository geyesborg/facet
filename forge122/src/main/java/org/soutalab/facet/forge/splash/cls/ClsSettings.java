package org.soutalab.facet.forge.splash.cls;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

record ClsSettings(boolean enabled, String root, List<String> random, int fps) {
    private static final Pattern LINE_SEPARATOR = Pattern.compile("\\R");
    private static final Pattern RANDOM_CONFIGS_OPEN =
            Pattern.compile("S:random_configs\\s*<");

    static ClsSettings parse(String config) {
        boolean enabled = true;
        String root = "sample/default";
        int fps = 75;
        List<String> random = new ArrayList<>();
        boolean list = false;
        for (String raw : LINE_SEPARATOR.split(config)) {
            String line = asciiStrip(raw);
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (list) {
                if (line.equals(">")) list = false;
                else if (random.size() < 128) random.add(line);
                continue;
            }
            if (RANDOM_CONFIGS_OPEN.matcher(line).matches()) {
                list = true;
                continue;
            }
            int separator = line.indexOf('=');
            if (separator < 0) continue;
            String key = asciiStrip(line.substring(0, separator));
            String value = asciiStrip(line.substring(separator + 1));
            switch (key) {
                case "B:use_custom" -> enabled = useCustomValue(value, enabled);
                case "S:screen_config" -> root = value;
                case "I:fps_limit" -> fps = fpsValue(value, fps);
                default -> { }
            }
        }
        if (list) throw ClsExpression.invalid("unterminated random_configs");
        return new ClsSettings(enabled, root, List.copyOf(random), fps);
    }

    /**
     * Parses {@code I:fps_limit} clamped to 2..300. An ASCII integer literal
     * past {@code int} range (for example {@code 9999999999}) makes
     * {@code Integer.parseInt} throw, so it used to fall back to the default
     * 75 even though {@code 1000} clamps to 300; such a literal now clamps by
     * sign. Anything that is not an ASCII integer literal keeps the previous
     * value, as a malformed optional field did before. The ASCII check runs
     * before {@code parseInt}, which also accepts Unicode decimal digits
     * ({@code Character.digit}), so an Arabic-Indic or fullwidth spelling
     * used to install as the canonical limit instead of keeping the
     * previous value like other malformed spellings.
     */
    static int fpsValue(String value, int fallback) {
        int start = value.startsWith("+") || value.startsWith("-") ? 1 : 0;
        if (start == value.length()) return fallback;
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return fallback;
        }
        try {
            return Math.clamp(Integer.parseInt(value), 2, 300);
        } catch (NumberFormatException overflow) {
            return value.startsWith("-") ? 2 : 300;
        }
    }

    /**
     * Parses {@code B:use_custom} with the tree's boolean grammar
     * ({@code 1}/{@code true} on, {@code 0}/{@code false} off, ASCII
     * case-insensitive; the splash package stays dependency-free, so the
     * grammar is mirrored here rather than imported). {@code
     * Boolean.parseBoolean} read {@code 1} and every unrecognised value as
     * off, so a typo silently disabled the custom splash; an unrecognised
     * value now keeps the previous setting, as a malformed
     * {@code I:fps_limit} already does.
     */
    static boolean useCustomValue(String value, boolean fallback) {
        if (value.equals("1") || asciiEqualsIgnoreCase(value, "true")) return true;
        if (value.equals("0") || asciiEqualsIgnoreCase(value, "false")) return false;
        return fallback;
    }

    private static boolean asciiEqualsIgnoreCase(String value, String canonical) {
        if (value.length() != canonical.length()) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') c = (char) (c + ('a' - 'A'));
            if (c != canonical.charAt(i)) return false;
        }
        return true;
    }

    /**
     * Strips ASCII whitespace only (space/tab/CR/LF/VT/FF), matching the
     * {@code \s} in the {@code random_configs} pattern above. {@code String.strip}
     * also removes Unicode whitespace and the U+001C-U+001F separators, so an
     * em-space or separator-padded key or value was recognised as canonical
     * even though the same pad already misses in the pattern seat.
     */
    static String asciiStrip(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isAsciiWhitespace(text.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
    }
}
