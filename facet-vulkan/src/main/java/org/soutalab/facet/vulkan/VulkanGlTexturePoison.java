package org.soutalab.facet.vulkan;

/**
 * Mirror-poison spec split out of {@link VulkanGlTexture} (issue #449): the
 * {@code facet.vulkan.mirrorPoison} / {@code mirrorPoisonFlat} property parsing
 * and the per-texture poison colour lookup. All state is static and
 * process-global, exactly as it was inside the texture class.
 */
final class VulkanGlTexturePoison {

    private VulkanGlTexturePoison() {
    }


    /**
     * GL names whose mirrored pixels are replaced by a flat colour, as {@code id=AARRGGBB,id=AARRGGBB}.
     * <p>
     * The one question the frame cannot otherwise answer: whether a draw samples <em>this</em> image. The content of the
     * mirror is proven by the dump above, so if the terrain is still black while this image holds the atlas, either the
     * descriptor names another image or the black comes from what multiplies the sample. Painting the mirror magenta and
     * looking at the frame separates those two, which no amount of reading the code can.
     */
    private static final String MIRROR_POISON = org.soutalab.facet.core.FacetDebugFlags.probeString("facet.vulkan.mirrorPoison");

    /**
     * GL names whose mirror is filled with ONE flat colour, as {@code id=AARRGGBB,id=AARRGGBB}.
     * <p>
     * Not the same instrument as {@code MIRROR_POISON}: that one is a per-texel checkerboard of the colour and its
     * inverse, which is what detects a degenerate texture mapping but also lets the sample land on the inverse -
     * and the inverse of white is black, so a light map poisoned that way can zero the whole shading term and hide the
     * answer. This one writes the same colour over every texel of level 0 (the mip chain is blitted from it, so every
     * level is flat too) and is sticky across every write path, which is what makes "does this draw sample that image"
     * a question with only two possible answers.
     */
    private static final String MIRROR_POISON_FLAT = org.soutalab.facet.core.FacetDebugFlags.probeString("facet.vulkan.mirrorPoisonFlat");

    /** {@return the one colour to fill this texture's mirror with, or 0 to write the real pixels}. */
    static int flatPoisonFor(int glTextureId) {
        return FLAT_POISONS.get(glTextureId);
    }

    /** {@return the flat colour to write instead of this texture's pixels, or 0 to write the real ones}. */
    static int poisonFor(int glTextureId) {
        return POISONS.get(glTextureId);
    }

    private static final it.unimi.dsi.fastutil.ints.Int2IntMap POISONS = parseColours(MIRROR_POISON);
    private static final it.unimi.dsi.fastutil.ints.Int2IntMap FLAT_POISONS = parseColours(MIRROR_POISON_FLAT);

    /** Parses {@code id=RRGGBB,id=...} once; this used to split the property on every upload. */
    static it.unimi.dsi.fastutil.ints.Int2IntMap parseColours(String spec) {
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap colours = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        if (spec == null || spec.isEmpty()) {
            return colours;
        }
        for (String part : spec.split(",")) {
            int equals = part.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            try {
                colours.put(parseAsciiInt(asciiTrim(part.substring(0, equals))),
                        (int) parseAsciiLongHex(asciiTrim(part.substring(equals + 1))));
            } catch (NumberFormatException ignored) {
                // A malformed entry names no texture; the real pixels are written.
            }
        }
        return colours;
    }

    static it.unimi.dsi.fastutil.ints.IntOpenHashSet parseIds(String spec) {
        it.unimi.dsi.fastutil.ints.IntOpenHashSet ids = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
        if (spec == null || spec.isEmpty()) {
            return ids;
        }
        for (String part : spec.split(",")) {
            try {
                ids.add(parseAsciiInt(asciiTrim(part)));
            } catch (NumberFormatException ignored) {
                // A malformed entry names no texture.
            }
        }
        return ids;
    }

    /**
     * Parses an ASCII decimal token. {@code Integer.parseInt} alone also
     * accepts Unicode digits ({@code Character.digit}: fullwidth,
     * Arabic-Indic, Devanagari), so a garbled id canonicalised onto a
     * real GL texture id and overwrote the canonical entry by list
     * order; token digits are ASCII, like the token whitespace below.
     * The optional ASCII sign and leading zeros parse as before, and
     * overflow still throws into the malformed-entry catch.
     */
    private static int parseAsciiInt(String value) {
        requireAsciiDigits(value, false);
        return Integer.parseInt(value);
    }

    /** Hex form of {@link #parseAsciiInt}: ASCII digits and {@code a-f}/{@code A-F} only. */
    private static long parseAsciiLongHex(String value) {
        requireAsciiDigits(value, true);
        return Long.parseLong(value, 16);
    }

    private static void requireAsciiDigits(String value, boolean hex) {
        int start = value.startsWith("+") || value.startsWith("-") ? 1 : 0;
        if (start == value.length()) {
            throw new NumberFormatException(value);
        }
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean digit = c >= '0' && c <= '9'
                    || hex && (c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F');
            if (!digit) {
                throw new NumberFormatException(value);
            }
        }
    }

    /**
     * Trims ASCII whitespace (space/tab/CR/LF/VT/FF) only, unlike
     * {@code String.trim} removing every control at or below space and
     * landing a control-padded entry as canonical.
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
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
    }
}
