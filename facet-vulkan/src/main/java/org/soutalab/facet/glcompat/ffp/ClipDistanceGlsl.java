package org.soutalab.facet.glcompat.ffp;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


/** Shared varying declarations and expressions for FFP and Iris fragment clipping. */
public final class ClipDistanceGlsl {

    public static final String VS_OUT_DIST0 = "out vec4 glsm_ClipDist0;";
    public static final String VS_OUT_DIST1 = "out vec4 glsm_ClipDist1;";
    public static final String FS_IN_DIST0 = "in vec4 glsm_ClipDist0;";
    public static final String FS_IN_DIST1 = "in vec4 glsm_ClipDist1;";
    public static final String FS_DISCARD = "if (any(lessThan(glsm_ClipDist0, vec4(0.0))) || any(lessThan(glsm_ClipDist1, vec4(0.0)))) discard;\n";

    private ClipDistanceGlsl() {}

    public static void appendVsAssign(StringBuilder sb, String[] distances) {
        sb.append("  glsm_ClipDist0 = vec4(").append(distances[0]).append(", ").append(distances[1]).append(", ").append(distances[2]).append(", ").append(distances[3]).append(");\n");
        sb.append("  glsm_ClipDist1 = vec4(").append(distances[4]).append(", ").append(distances[5]).append(", ").append(distances[6]).append(", ").append(distances[7]).append(");\n");
    }
}
