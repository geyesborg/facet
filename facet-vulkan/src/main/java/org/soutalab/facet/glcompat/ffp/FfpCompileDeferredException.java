package org.soutalab.facet.glcompat.ffp;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


/**
 * A first-seen FFP variant's shader compile outlived the frame budget the
 * variant was created under (#3117). This is a deferral, not a failure: the
 * abandoned compile's result is harvested into the SPIR-V disk cache when
 * its worker finishes, so a later attempt at the same variant is served
 * from the cache. {@link ShaderCache} turns this into "no program yet" and
 * {@link ShaderManager} keeps the previous variant bound for the frame.
 */
public final class FfpCompileDeferredException extends RuntimeException {
    public FfpCompileDeferredException(String message) {
        super(message);
    }
}
