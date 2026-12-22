package org.soutalab.facet.forge.splash.cls;

import java.util.ArrayList;
import java.util.List;

record ClsSettings(boolean enabled, String root, List<String> random, int fps) {
    static ClsSettings parse(String config) {
        boolean enabled = true;
        String root = "sample/default";
        int fps = 75;
        List<String> random = new ArrayList<>();
        boolean list = false;
        for (String raw : config.split("\\R")) {
            String line = asciiStrip(raw);
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (list) {
                if (line.equals(">")) list = false;
                else if (random.size() < 128) random.add(line);
                continue;
            }
            if (line.matches("S:random_configs\\s*<")) {
                list = true;
                continue;
            }
            int separator = line.indexOf('=');
            if (separator < 0) continue;
            String key = asciiStrip(line.substring(0, separator));
            String value = asciiStrip(line.substring(separator + 1));
            switch (key) {
                case "B:use_custom" -> enabled = Boolean.parseBoolean(value);
                case "S:screen_config" -> root = value;
                case "I:fps_limit" -> {
                    try {
                        fps = Math.clamp(Integer.parseInt(value), 2, 300);
                    } catch (NumberFormatException ignored) {
                        // Keep the default for a malformed optional field.
                    }
                }
                default -> { }
            }
        }
        if (list) throw ClsExpression.invalid("unterminated random_configs");
        return new ClsSettings(enabled, root, List.copyOf(random), fps);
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
