package org.soutalab.facet.glcompat.ffp;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */

import java.util.List;

public enum Instancing {
    NONE(""),
    TEMPLATE("_instanced"),
    CUBE("_cubeinstanced"),
    PARTICLE("_particleinstanced"),
    WEATHER("_weatherinstanced");

    /**
     * Every kind in declaration (ordinal) order, frozen: {@code VertexKey}
     * decodes its packed instancing bits through this table
     * ({@code VALUES.get(ordinal)}) and guards the field width with its
     * size, so a holder rewriting an entry of the old public array would
     * silently decode packed keys to the wrong instancing kind. {@code List.of}
     * keeps the same ordinal order and refuses writes.
     */
    public static final List<Instancing> VALUES = List.of(
            NONE, TEMPLATE, CUBE, PARTICLE, WEATHER);

    public final String variantSuffix;

    Instancing(String variantSuffix) {
        this.variantSuffix = variantSuffix;
    }

    public boolean hasInstanceHead() {
        return this == TEMPLATE || this == CUBE;
    }
}
