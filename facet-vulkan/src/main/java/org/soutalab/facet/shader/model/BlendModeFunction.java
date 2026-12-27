/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 */
package org.soutalab.facet.shader.model;

import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.shader.BlendFactor;
import org.soutalab.facet.shader.ShaderLogger;

import java.util.Optional;

public enum BlendModeFunction {
    ZERO(GL11.GL_ZERO, BlendFactor.ZERO),
    ONE(GL11.GL_ONE, BlendFactor.ONE),
    SRC_COLOR(GL11.GL_SRC_COLOR, BlendFactor.SRC_COLOR),
    ONE_MINUS_SRC_COLOR(GL11.GL_ONE_MINUS_SRC_COLOR, BlendFactor.ONE_MINUS_SRC_COLOR),
    DST_COLOR(GL11.GL_DST_COLOR, BlendFactor.DST_COLOR),
    ONE_MINUS_DST_COLOR(GL11.GL_ONE_MINUS_DST_COLOR, BlendFactor.ONE_MINUS_DST_COLOR),
    SRC_ALPHA(GL11.GL_SRC_ALPHA, BlendFactor.SRC_ALPHA),
    ONE_MINUS_SRC_ALPHA(GL11.GL_ONE_MINUS_SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA),
    DST_ALPHA(GL11.GL_DST_ALPHA, BlendFactor.DST_ALPHA),
    ONE_MINUS_DST_ALPHA(GL11.GL_ONE_MINUS_DST_ALPHA, BlendFactor.ONE_MINUS_DST_ALPHA),
    SRC_ALPHA_SATURATE(GL11.GL_SRC_ALPHA_SATURATE, BlendFactor.SRC_ALPHA_SATURATE);

    private final int glId;
    private final BlendFactor blendFactor;

    BlendModeFunction(int glId, BlendFactor blendFactor) {
        this.glId = glId;
        this.blendFactor = blendFactor;
    }

    public static Optional<BlendModeFunction> fromString(String name) {
        // The exact pack spellings are disjoint from the enum names, so
        // checking them first resolves the same factors without the
        // throw (and its stack trace) every camelCase and lower-case
        // spelling used to pay before reaching the switch.
        final BlendModeFunction exact = exactPackSpelling(name);
        if (exact != null) {
            return Optional.of(exact);
        }
        // Exact switch instead of valueOf in a try/catch: a mixed-case
        // or mistyped pack spelling is refused (or normalised below)
        // without throwing and catching an IllegalArgumentException.
        final BlendModeFunction canonical = canonicalName(name);
        if (canonical != null) {
            return Optional.of(canonical);
        }
        // Not an enum name. Some packs spell blend factors in the camelCase form used by the
        // GLSL / OptiFine documentation (srcAlpha, oneMinusSrcAlpha, ...); accept those too by
        // normalizing to the enum spelling before giving up. The underscore spelling folds
        // case the same way (src_alpha already resolved): camel-normalizing it inserted a
        // second underscore before a capital after one, so Src_Alpha became SRC__ALPHA and
        // the whole blend directive dropped, while SRC_ALPHA, src_alpha and srcAlpha all
        // named the same factor.
        // Try the camel normalisation first and build the plain
        // upper-case one only when it does not resolve: the array
        // form built both strings (two builders, two fresh strings
        // and the array) up front, so a spelling the first
        // normalisation already resolved still paid for the second.
        // Order and ruling are unchanged.
        final BlendModeFunction camel = canonicalName(toEnumSpelling(name));
        if (camel != null) {
            return Optional.of(camel);
        }
        final BlendModeFunction upper = canonicalName(asciiUpper(name));
        if (upper != null) {
            return Optional.of(upper);
        }

        ShaderLogger.LOGGER.warn("Invalid blend mode! " + name);
        return Optional.empty();
    }

    /** The canonical enum names, resolved by exact switch: see {@link #fromString}. */
    private static BlendModeFunction canonicalName(String name) {
        return switch (name) {
            case "ZERO" -> ZERO;
            case "ONE" -> ONE;
            case "SRC_COLOR" -> SRC_COLOR;
            case "ONE_MINUS_SRC_COLOR" -> ONE_MINUS_SRC_COLOR;
            case "DST_COLOR" -> DST_COLOR;
            case "ONE_MINUS_DST_COLOR" -> ONE_MINUS_DST_COLOR;
            case "SRC_ALPHA" -> SRC_ALPHA;
            case "ONE_MINUS_SRC_ALPHA" -> ONE_MINUS_SRC_ALPHA;
            case "DST_ALPHA" -> DST_ALPHA;
            case "ONE_MINUS_DST_ALPHA" -> ONE_MINUS_DST_ALPHA;
            case "SRC_ALPHA_SATURATE" -> SRC_ALPHA_SATURATE;
            default -> null;
        };
    }

    /**
     * The exact camelCase and lower-case underscore spellings packs write,
     * resolved directly: each one used to build both normalised strings
     * (two builders, two fresh strings and a spelling array) and run a
     * second lookup before landing on the same factor. Any other
     * spelling still takes the general normalising path below unchanged.
     */
    private static BlendModeFunction exactPackSpelling(String name) {
        return switch (name) {
            case "zero" -> ZERO;
            case "one" -> ONE;
            case "srcColor", "src_color" -> SRC_COLOR;
            case "oneMinusSrcColor", "one_minus_src_color" -> ONE_MINUS_SRC_COLOR;
            case "dstColor", "dst_color" -> DST_COLOR;
            case "oneMinusDstColor", "one_minus_dst_color" -> ONE_MINUS_DST_COLOR;
            case "srcAlpha", "src_alpha" -> SRC_ALPHA;
            case "oneMinusSrcAlpha", "one_minus_src_alpha" -> ONE_MINUS_SRC_ALPHA;
            case "dstAlpha", "dst_alpha" -> DST_ALPHA;
            case "oneMinusDstAlpha", "one_minus_dst_alpha" -> ONE_MINUS_DST_ALPHA;
            case "srcAlphaSaturate", "src_alpha_saturate" -> SRC_ALPHA_SATURATE;
            default -> null;
        };
    }

    private static String toEnumSpelling(String name) {
        // Blend factor names are ASCII, so the camel boundary and the
        // upper-casing are ASCII-only too: String.toUpperCase also folds
        // Unicode case, so a long-s camelCase spelling of SRC_ALPHA
        // landed as the canonical factor instead of refusing as unknown
        // like any mistyped blend factor.
        // Scan first: a spelling with no ASCII lower-case and no
        // capital past the first character is already its own enum
        // spelling, so hand it back unchanged instead of building an
        // identical copy. Only a spelling that actually changes pays
        // for the builder, seeded with the prefix already scanned.
        int firstChange = -1;
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' && i > 0) {
                firstChange = i;
                break;
            }
        }
        if (firstChange < 0) {
            return name;
        }
        final StringBuilder builder = new StringBuilder(name.length() + 4);
        builder.append(name, 0, firstChange);

        for (int i = firstChange; i < name.length(); i++) {
            final char c = name.charAt(i);

            if (c >= 'A' && c <= 'Z' && i > 0) {
                builder.append('_');
            }

            builder.append(c >= 'a' && c <= 'z' ? (char) (c - ('a' - 'A')) : c);
        }

        return builder.toString();
    }

    /** ASCII-only upper-casing, for the underscore spelling: see {@link #toEnumSpelling}. */
    private static String asciiUpper(String name) {
        // Same scan-first ruling: no ASCII lower-case, no copy.
        int firstLower = -1;
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            if (c >= 'a' && c <= 'z') {
                firstLower = i;
                break;
            }
        }
        if (firstLower < 0) {
            return name;
        }
        final StringBuilder builder = new StringBuilder(name.length());
        builder.append(name, 0, firstLower);

        for (int i = firstLower; i < name.length(); i++) {
            final char c = name.charAt(i);
            builder.append(c >= 'a' && c <= 'z' ? (char) (c - ('a' - 'A')) : c);
        }

        return builder.toString();
    }

    public int getGlId() {
        return glId;
    }

    public BlendFactor toBlendFactor() {
        return blendFactor;
    }

    public static BlendFactor toBlendFactor(int glId) {
        // Switch on the GL constants instead of scanning values():
        // values() clones the eleven-element enum array on every call,
        // and GlBlendState.toAttachmentBlendSpec() calls this four
        // times per blend state it converts. The constants are the
        // same glIds the enum entries carry, and an unknown id still
        // falls back to ONE.
        return switch (glId) {
            case GL11.GL_ZERO -> BlendFactor.ZERO;
            case GL11.GL_ONE -> BlendFactor.ONE;
            case GL11.GL_SRC_COLOR -> BlendFactor.SRC_COLOR;
            case GL11.GL_ONE_MINUS_SRC_COLOR -> BlendFactor.ONE_MINUS_SRC_COLOR;
            case GL11.GL_DST_COLOR -> BlendFactor.DST_COLOR;
            case GL11.GL_ONE_MINUS_DST_COLOR -> BlendFactor.ONE_MINUS_DST_COLOR;
            case GL11.GL_SRC_ALPHA -> BlendFactor.SRC_ALPHA;
            case GL11.GL_ONE_MINUS_SRC_ALPHA -> BlendFactor.ONE_MINUS_SRC_ALPHA;
            case GL11.GL_DST_ALPHA -> BlendFactor.DST_ALPHA;
            case GL11.GL_ONE_MINUS_DST_ALPHA -> BlendFactor.ONE_MINUS_DST_ALPHA;
            case GL11.GL_SRC_ALPHA_SATURATE -> BlendFactor.SRC_ALPHA_SATURATE;
            default -> BlendFactor.ONE;
        };
    }
}
