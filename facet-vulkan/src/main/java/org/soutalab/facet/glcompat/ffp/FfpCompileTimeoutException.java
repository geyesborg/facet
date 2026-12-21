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
 * An FFP variant's shader compile outlived the shaderc deadline (#3117).
 * A distinct type so the timeout is tellable from a hard compile failure
 * without parsing messages: the abandoned compile's result is harvested
 * into the SPIR-V disk cache when its worker finishes, so a later attempt
 * at the same variant is served from the cache, while a broken stage
 * fails the same way on every attempt.
 */
public final class FfpCompileTimeoutException extends RuntimeException {
    public FfpCompileTimeoutException(String message) {
        super(message);
    }
}
