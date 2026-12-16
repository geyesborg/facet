package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_FILL;
import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_LINE;
import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_POINT;

/**
 * GL's polygon fill mode - {@code glPolygonMode}'s front and back values - encoded in the one int the
 * immediate state array carries as its polygon slot.
 * <p>
 * The slot did not exist: every immediate family and the model pipeline hardcoded
 * {@code VK_POLYGON_MODE_FILL}, so a mod's wireframe or point overlay batch drawn through Lane 2 rendered
 * filled while every state readback agreed with it. Vulkan rasterization has one polygon mode for both
 * faces, so the encoding follows the Lane 3 key's rule ({@code DirectGlStateTracker} feeds
 * {@code RenderStateKey} the front face's mode): the front governs, and a back-only mode is the stated
 * loss both lanes share. {@link #FILL} is 0, so a scene that never calls {@code glPolygonMode} captures
 * the same state - and selects the same pipeline - it always did.
 * <p>
 * LINE and POINT require the {@code fillModeNonSolid} device feature; where the device was not created
 * with it the mode degrades to FILL rather than naming a mode the device cannot execute, the same gate
 * {@code VulkanDirectGlSink.polygonOf} applies on Lane 3.
 */
public final class VulkanPolygonModeState {
    /** Filled polygons: GL's initial mode, and the old hardcoded answer. */
    public static final int FILL = 0;
    /** Wireframe: {@code GL_LINE}. */
    public static final int LINE = 1;
    /** Points: {@code GL_POINT}. */
    public static final int POINT = 2;

    /** GL enums, spelled out because this class must encode them without a GL context. */
    public static final int GL_POINT = 0x1B00;
    public static final int GL_LINE = 0x1B01;
    public static final int GL_FILL = 0x1B02;
    public static final int GL_FRONT = 0x0404;
    public static final int GL_BACK = 0x0405;
    public static final int GL_FRONT_AND_BACK = 0x0408;

    private VulkanPolygonModeState() {
    }

    /**
     * {@return the encoded state for one captured GL front mode}.
     * <p>
     * An unknown mode is treated as {@code GL_FILL}: GL would have raised {@code GL_INVALID_ENUM} and kept
     * the previous mode, and fill is the mode every caller that never asks starts with. The standard-state
     * signature's zeroed slot lands here too.
     */
    public static int encode(int glFrontMode) {
        switch (glFrontMode) {
            case GL_LINE:
                return LINE;
            case GL_POINT:
                return POINT;
            case GL_FILL:
            default:
                return FILL;
        }
    }

    /** {@return the {@code VkPolygonMode} for one encoded state}, gated on the device feature. */
    public static int vkPolygonMode(int state, boolean fillModeNonSolidEnabled) {
        if (!fillModeNonSolidEnabled) {
            return VK_POLYGON_MODE_FILL;
        }
        switch (state) {
            case LINE:
                return VK_POLYGON_MODE_LINE;
            case POINT:
                return VK_POLYGON_MODE_POINT;
            default:
                return VK_POLYGON_MODE_FILL;
        }
    }

    /** {@return a short name for one encoded state}, for the per-group diagnostics. */
    public static String describe(int state) {
        switch (state) {
            case LINE:
                return "line";
            case POINT:
                return "point";
            default:
                return "fill";
        }
    }
}
