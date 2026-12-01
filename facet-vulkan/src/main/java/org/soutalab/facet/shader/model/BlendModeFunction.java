/*
 * Derived from Iris / Angelica shader pack interpreter (LGPL-3.0).
 */
package org.soutalab.facet.shader.model;

import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.shader.BlendFactor;
import org.soutalab.facet.shader.ShaderLogger;

import java.util.Locale;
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
        try {
            return Optional.of(BlendModeFunction.valueOf(name));
        } catch (IllegalArgumentException e) {
            // Not an enum name. Some packs spell blend factors in the camelCase form used by the
            // GLSL / OptiFine documentation (srcAlpha, oneMinusSrcAlpha, ...); accept those too by
            // normalizing to the enum spelling before giving up.
            final String normalized = toEnumSpelling(name);

            if (!normalized.equals(name)) {
                try {
                    return Optional.of(BlendModeFunction.valueOf(normalized));
                } catch (IllegalArgumentException ignored) {
                    // Fall through to the warning below.
                }
            }

            ShaderLogger.LOGGER.warn("Invalid blend mode! " + name);
            return Optional.empty();
        }
    }

    private static String toEnumSpelling(String name) {
        final StringBuilder builder = new StringBuilder(name.length() + 4);

        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);

            if (Character.isUpperCase(c) && i > 0) {
                builder.append('_');
            }

            builder.append(c);
        }

        return builder.toString().toUpperCase(Locale.ROOT);
    }

    public int getGlId() {
        return glId;
    }

    public BlendFactor toBlendFactor() {
        return blendFactor;
    }

    public static BlendFactor toBlendFactor(int glId) {
        for (BlendModeFunction fn : values()) {
            if (fn.glId == glId) {
                return fn.blendFactor;
            }
        }
        return BlendFactor.ONE;
    }
}
