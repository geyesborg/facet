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
        return fromString(name, 0, name.length());
    }

    /**
     * The factor named by {@code name[start, end)}, matched where it
     * sits instead of being cut out first: the per-buffer blend
     * directive scanned its four factor runs in place, then copied
     * each one out with substring solely for this lookup. The exact
     * and canonical spellings compare against the bounds, the
     * normalisations build a string only when a character actually
     * changes (and an unchanged normalisation is the canonical check
     * already done, so it is skipped), and the name is substringed
     * only for the invalid-factor warning. Every spelling resolves
     * or refuses exactly as the whole-string form ruled.
     */
    public static Optional<BlendModeFunction> fromString(String name, int start, int end) {
        // The exact pack spellings and the canonical enum names are
        // disjoint, so one dispatch resolves both without the throw
        // (and its stack trace) every camelCase and lower-case
        // spelling used to pay before reaching the switch. A mixed-case
        // or mistyped pack spelling is refused (or normalised below)
        // without throwing and catching an IllegalArgumentException.
        final BlendModeFunction exact = exactOrCanonical(name, start, end);
        if (exact != null) {
            return Optional.of(exact);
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
        final String camelSpelling = toEnumSpelling(name, start, end);
        if (camelSpelling != null) {
            final BlendModeFunction camel = canonicalName(camelSpelling);
            if (camel != null) {
                return Optional.of(camel);
            }
        }
        final String upperSpelling = asciiUpper(name, start, end);
        if (upperSpelling != null) {
            final BlendModeFunction upper = canonicalName(upperSpelling);
            if (upper != null) {
                return Optional.of(upper);
            }
        }

        ShaderLogger.LOGGER.warn("Invalid blend mode! " + name.substring(start, end));
        return Optional.empty();
    }

    /** Whether {@code name[start, start + expected.length())} is {@code expected}. */
    private static boolean matches(String name, int start, String expected) {
        return name.regionMatches(start, expected, 0, expected.length());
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
     * The exact pack spellings (camelCase and lower-case underscore)
     * and the canonical enum names at {@code name[start, end)},
     * resolved by one dispatch: the two bounds chains this replaces
     * tried up to 23 length checks and several shared-prefix
     * {@code regionMatches} per factor (four factors per blend
     * directive, at pack load), so a late-chain spelling like
     * {@code oneMinusDstAlpha} paid for every earlier entry. Length
     * picks the bucket, the first character (and the one
     * distinguishing character inside a family) picks the spelling,
     * and each spelling pays one {@code regionMatches}. The spelling
     * sets are disjoint and every entry resolves exactly as the
     * chains ruled; any other spelling still takes the general
     * normalising path in {@link #fromString} unchanged.
     */
    private static BlendModeFunction exactOrCanonical(String name, int start, int end) {
        return switch (end - start) {
            case 3 -> switch (name.charAt(start)) {
                case 'o' -> matches(name, start, "one") ? ONE : null;
                case 'O' -> matches(name, start, "ONE") ? ONE : null;
                default -> null;
            };
            case 4 -> switch (name.charAt(start)) {
                case 'z' -> matches(name, start, "zero") ? ZERO : null;
                case 'Z' -> matches(name, start, "ZERO") ? ZERO : null;
                default -> null;
            };
            case 8 -> switch (name.charAt(start)) {
                case 's' -> name.charAt(start + 3) == 'C'
                        ? (matches(name, start, "srcColor") ? SRC_COLOR : null)
                        : (matches(name, start, "srcAlpha") ? SRC_ALPHA : null);
                case 'd' -> name.charAt(start + 3) == 'C'
                        ? (matches(name, start, "dstColor") ? DST_COLOR : null)
                        : (matches(name, start, "dstAlpha") ? DST_ALPHA : null);
                default -> null;
            };
            case 9 -> switch (name.charAt(start)) {
                case 's' -> name.charAt(start + 4) == 'c'
                        ? (matches(name, start, "src_color") ? SRC_COLOR : null)
                        : (matches(name, start, "src_alpha") ? SRC_ALPHA : null);
                case 'd' -> name.charAt(start + 4) == 'c'
                        ? (matches(name, start, "dst_color") ? DST_COLOR : null)
                        : (matches(name, start, "dst_alpha") ? DST_ALPHA : null);
                case 'S' -> name.charAt(start + 4) == 'C'
                        ? (matches(name, start, "SRC_COLOR") ? SRC_COLOR : null)
                        : (matches(name, start, "SRC_ALPHA") ? SRC_ALPHA : null);
                case 'D' -> name.charAt(start + 4) == 'C'
                        ? (matches(name, start, "DST_COLOR") ? DST_COLOR : null)
                        : (matches(name, start, "DST_ALPHA") ? DST_ALPHA : null);
                default -> null;
            };
            case 16 -> switch (name.charAt(start)) {
                case 'o' -> name.charAt(start + 8) == 'S'
                        ? (name.charAt(start + 11) == 'C'
                                ? (matches(name, start, "oneMinusSrcColor") ? ONE_MINUS_SRC_COLOR : null)
                                : (matches(name, start, "oneMinusSrcAlpha") ? ONE_MINUS_SRC_ALPHA : null))
                        : (name.charAt(start + 11) == 'C'
                                ? (matches(name, start, "oneMinusDstColor") ? ONE_MINUS_DST_COLOR : null)
                                : (matches(name, start, "oneMinusDstAlpha") ? ONE_MINUS_DST_ALPHA : null));
                case 's' -> matches(name, start, "srcAlphaSaturate") ? SRC_ALPHA_SATURATE : null;
                default -> null;
            };
            case 18 -> switch (name.charAt(start)) {
                case 's' -> matches(name, start, "src_alpha_saturate") ? SRC_ALPHA_SATURATE : null;
                case 'S' -> matches(name, start, "SRC_ALPHA_SATURATE") ? SRC_ALPHA_SATURATE : null;
                default -> null;
            };
            case 19 -> switch (name.charAt(start)) {
                case 'o' -> name.charAt(start + 10) == 's'
                        ? (name.charAt(start + 14) == 'c'
                                ? (matches(name, start, "one_minus_src_color") ? ONE_MINUS_SRC_COLOR : null)
                                : (matches(name, start, "one_minus_src_alpha") ? ONE_MINUS_SRC_ALPHA : null))
                        : (name.charAt(start + 14) == 'c'
                                ? (matches(name, start, "one_minus_dst_color") ? ONE_MINUS_DST_COLOR : null)
                                : (matches(name, start, "one_minus_dst_alpha") ? ONE_MINUS_DST_ALPHA : null));
                case 'O' -> name.charAt(start + 10) == 'S'
                        ? (name.charAt(start + 14) == 'C'
                                ? (matches(name, start, "ONE_MINUS_SRC_COLOR") ? ONE_MINUS_SRC_COLOR : null)
                                : (matches(name, start, "ONE_MINUS_SRC_ALPHA") ? ONE_MINUS_SRC_ALPHA : null))
                        : (name.charAt(start + 14) == 'C'
                                ? (matches(name, start, "ONE_MINUS_DST_COLOR") ? ONE_MINUS_DST_COLOR : null)
                                : (matches(name, start, "ONE_MINUS_DST_ALPHA") ? ONE_MINUS_DST_ALPHA : null));
                default -> null;
            };
            default -> null;
        };
    }

    /**
     * The enum spelling of {@code name[start, end)}, or null when it
     * already is its own enum spelling (the canonical bounds check
     * above already ruled on that form).
     */
    private static String toEnumSpelling(String name, int start, int end) {
        // Blend factor names are ASCII, so the camel boundary and the
        // upper-casing are ASCII-only too: String.toUpperCase also folds
        // Unicode case, so a long-s camelCase spelling of SRC_ALPHA
        // landed as the canonical factor instead of refusing as unknown
        // like any mistyped blend factor.
        // Scan first: a spelling with no ASCII lower-case and no
        // capital past the first character is already its own enum
        // spelling, so build nothing. Only a spelling that actually
        // changes pays for the builder, seeded with the prefix
        // already scanned.
        int firstChange = -1;
        for (int i = start; i < end; i++) {
            final char c = name.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' && i > start) {
                firstChange = i;
                break;
            }
        }
        if (firstChange < 0) {
            return null;
        }
        final StringBuilder builder = new StringBuilder(end - start + 4);
        builder.append(name, start, firstChange);

        for (int i = firstChange; i < end; i++) {
            final char c = name.charAt(i);

            if (c >= 'A' && c <= 'Z' && i > start) {
                builder.append('_');
            }

            builder.append(c >= 'a' && c <= 'z' ? (char) (c - ('a' - 'A')) : c);
        }

        return builder.toString();
    }

    /**
     * ASCII-only upper-casing of {@code name[start, end)}, for the
     * underscore spelling: see {@link #toEnumSpelling}. Null when
     * there is no ASCII lower-case to fold (the canonical bounds
     * check already ruled on that form).
     */
    private static String asciiUpper(String name, int start, int end) {
        // Same scan-first ruling: no ASCII lower-case, no copy.
        int firstLower = -1;
        for (int i = start; i < end; i++) {
            final char c = name.charAt(i);
            if (c >= 'a' && c <= 'z') {
                firstLower = i;
                break;
            }
        }
        if (firstLower < 0) {
            return null;
        }
        final StringBuilder builder = new StringBuilder(end - start);
        builder.append(name, start, firstLower);

        for (int i = firstLower; i < end; i++) {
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
