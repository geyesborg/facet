package org.soutalab.facet.core;

/**
 * The one parse for the tree's boolean {@code -Dfacet.*} switches.
 * <p>
 * The legs arm the debug instruments with {@code =1} (the spelling the vulkan
 * instruments grew up with: {@code Lane1SinkTrace} / {@code SampledTexelCapture}),
 * but most switches were read with {@link Boolean#getBoolean} or
 * {@link Boolean#parseBoolean}, which read {@code "1"} as false - so a leg could
 * run two full runs with every probe gated off and no way to tell from the logs
 * (the LittleTiles discriminator leg, COMPAT-LT-PATH-DISCRIM-2026-11-30, is the
 * recorded instance; its adapter was first repaired alone, this class is the
 * tree-wide form of the same repair). Two spellings were worse than silent:
 * the default-on switches read as {@code parseBoolean(getProperty(name, "true"))}
 * turned <em>off</em> when a leg passed {@code =1} intending on.
 * <p>
 * The grammar, for every switch that resolves through here: {@code "1"} and
 * {@code "true"} (any case) are on, {@code "0"} and {@code "false"} (any case)
 * are off, and an unset or unrecognised value resolves to the switch's own
 * default. Surrounding whitespace is ignored. The deliberate exception is the
 * mod-programs family of default-on switches, whose rule is "on unless the
 * value reads {@code false}" (pinned by {@code BoundTargetRouteDefaultTest});
 * those do not resolve through here. Numeric {@code -Dfacet.*} knobs resolve
 * through {@link #integer(String, int)} / {@link #longValue(String, long)},
 * which keep {@link Integer#getInteger}'s / {@link Long#getLong}'s decode
 * grammar and add the same surrounding-whitespace rule.
 */
public final class DebugProps {

    private DebugProps() {
    }

    /** Reads the named switch, defaulting off when unset or unrecognised. */
    public static boolean bool(String name) {
        return parse(System.getProperty(name), false);
    }

    /** Reads the named switch with the given default for an unset or unrecognised value. */
    public static boolean bool(String name, boolean defaultValue) {
        return parse(System.getProperty(name), defaultValue);
    }

    /** The switch grammar over a raw property value; {@code null} resolves to the default. */
    public static boolean parse(String raw, boolean defaultValue) {
        if (raw == null) {
            return defaultValue;
        }
        String value = asciiTrim(raw);
        if (value.equals("1") || asciiEqualsIgnoreCase(value, "true")) {
            return true;
        }
        if (value.equals("0") || asciiEqualsIgnoreCase(value, "false")) {
            return false;
        }
        return defaultValue;
    }

    /** Reads the named numeric knob, resolving unset/unrecognised to the given default. */
    public static int integer(String name, int defaultValue) {
        return parseInt(System.getProperty(name), defaultValue);
    }

    /**
     * The numeric-knob grammar over a raw property value; {@code null} resolves to
     * the default. This is {@link Integer#getInteger}'s own grammar - it decodes,
     * so decimal, {@code 0x}/{@code #} hex, leading-{@code 0} octal and a leading
     * sign all keep the values they have today - with the one repair the boolean
     * switches already carry: surrounding ASCII whitespace is ignored, so a padded
     * {@code " 0 "} is the value asked for instead of silently resolving to the
     * default. A control or Unicode pad is not switch whitespace and stays
     * unrecognised, as do empty, garbled and out-of-range values.
     */
    public static int parseInt(String raw, int defaultValue) {
        if (raw == null) {
            return defaultValue;
        }
        try {
            return Integer.decode(asciiTrim(raw)).intValue();
        } catch (NumberFormatException unrecognised) {
            return defaultValue;
        }
    }

    /** Reads the named long numeric knob, resolving unset/unrecognised to the given default. */
    public static long longValue(String name, long defaultValue) {
        return parseLong(System.getProperty(name), defaultValue);
    }

    /**
     * The long form of {@link #parseInt(String, int)}: {@link Long#getLong}'s
     * own decode grammar (decimal, {@code 0x}/{@code #} hex, leading-{@code 0}
     * octal, leading sign) with surrounding ASCII whitespace ignored, so a
     * padded {@code " 0 "} is the value asked for instead of silently
     * resolving to the default. A control or Unicode pad stays unrecognised,
     * as do empty, garbled and out-of-range values; {@code null} resolves to
     * the default.
     */
    public static long parseLong(String raw, long defaultValue) {
        if (raw == null) {
            return defaultValue;
        }
        try {
            return Long.decode(asciiTrim(raw)).longValue();
        } catch (NumberFormatException unrecognised) {
            return defaultValue;
        }
    }

    /**
     * ASCII-only case-insensitive match: the true/false spellings are fixed
     * ASCII words, so a Unicode fold (long-s {@code fal\\u017fe}) is an
     * unrecognised value resolving to the default, not a disarm.
     */
    private static boolean asciiEqualsIgnoreCase(String value, String ascii) {
        if (value.length() != ascii.length()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                c = (char) (c + ('a' - 'A'));
            }
            if (c != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Trims ASCII whitespace only; a control pad is not switch whitespace. */
    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }
}
