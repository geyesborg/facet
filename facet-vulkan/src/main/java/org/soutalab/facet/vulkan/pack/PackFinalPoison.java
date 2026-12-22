/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The final-poison diagnostic control (firing pack B4): the system property
 * {@code facet.vulkan.packFinalPoison} names ONE colour, in {@code AARRGGBB}
 * hexadecimal (exactly eight hex digits, case-insensitive, surrounding whitespace
 * ignored - e.g. {@code FFFF00FF} is opaque magenta). When the property is set to a
 * well-formed value, {@link PackFrameExecutor} overwrites the swapchain image with
 * that colour immediately after any frame whose final stage actually drew, inside
 * the same command buffer, so the poison's presence in the presented image proves
 * the executor's final output reached present on that frame. A frame whose final
 * was skipped is never poisoned, so the control cannot manufacture the proof.
 * <p>
 * An unset, blank or malformed value is no poison at all: the normal path runs
 * untouched (the same rule the texture mirror poisons keep - a malformed entry
 * names nothing and the real pixels are written). The value is re-read on every
 * query rather than cached at class load, matching the fault-injection property's
 * per-activation read: a leg sets the property before launch, and tests can set
 * and clear it without class-load timing tricks.
 * <p>
 * The application count rides the {@code FACET_VERIFY} summary
 * ({@code packFinalPoison=} / {@code packFinalPoisonApplied=}), so a leg reads
 * both the configured colour and how many frames it was applied to.
 */
public final class PackFinalPoison {

    private static final AtomicLong APPLIED = new AtomicLong();

    private PackFinalPoison() {
    }

    /** One parsed property value: whether a poison is in force, and its colour. */
    public record Spec(boolean enabled, int argb) {

        /** The no-poison spec: the property is unset, blank or malformed. */
        public static final Spec DISABLED = new Spec(false, 0);

        /** The colour as normalised {@code [r, g, b, a]} floats for a clear value. */
        public float[] rgba() {
            return new float[]{
                    ((argb >>> 16) & 0xFF) / 255.0f,
                    ((argb >>> 8) & 0xFF) / 255.0f,
                    (argb & 0xFF) / 255.0f,
                    ((argb >>> 24) & 0xFF) / 255.0f};
        }

        /** The colour in the property's own grammar: eight uppercase hex digits. */
        public String hex() {
            return String.format("%08X", argb);
        }
    }

    /**
     * Parses one raw property value. Only exactly eight hex digits (after
     * trimming) form a colour; anything else - including a six-digit {@code RRGGBB}
     * with no alpha - is malformed and disables the poison.
     */
    public static Spec parse(String raw) {
        if (raw == null) {
            return Spec.DISABLED;
        }
        String trimmed = asciiTrim(raw);
        if (trimmed.length() != 8) {
            return Spec.DISABLED;
        }
        // Every character must be an ASCII hex digit: Long.parseLong alone
        // would also accept a leading '-' (a sign is not part of the AARRGGBB
        // grammar), and Character.digit would accept Unicode decimal and
        // fullwidth digits and fullwidth A-F, which the grammar does not write.
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex) {
                return Spec.DISABLED;
            }
        }
        return new Spec(true, (int) Long.parseLong(trimmed, 16));
    }

    /**
     * Trims ASCII whitespace only (space, tab, CR, LF, VT, FF). Property
     * whitespace is ASCII, so a control-padded colour is malformed and
     * disables the poison like an em-space pad, instead of
     * {@code String.trim} removing every control at or below space and
     * enabling the canonical colour.
     */
    private static String asciiTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000b' || c == '\f';
    }

    /** The poison in force right now, read from the system property. */
    public static Spec current() {
        return parse(System.getProperty("facet.vulkan.packFinalPoison"));
    }

    /** Counts one frame the poison was recorded onto. */
    public static void noteApplied() {
        APPLIED.incrementAndGet();
    }

    /** Frames the poison was recorded onto (the VERIFY line's {@code packFinalPoisonApplied}). */
    public static long applied() {
        return APPLIED.get();
    }
}
