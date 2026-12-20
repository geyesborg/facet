package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ProviderUniforms;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The provider-prefixed harvested uniforms ({@code dh*} DistantHorizons,
 * {@code clrwl_*} Colorwheel, {@code vx*} Voxy) are inert by design on
 * MC 1.12.2 - the rendering mod that would feed them does not exist, so
 * the zero writer is the honest value and the pack compile says so with a
 * dedicated per-provider line instead of letting them blend into the
 * generic unsupplied list. The classifier runs here directly; the log seat
 * inside the compiler is one line over its output.
 */
class ProviderUniformsContractTest {

    @Test
    void distantHorizonsCamelNamesClassify() {
        // The exact members the BSL yardstick declares (census list).
        for (String name : List.of("dhFarPlane", "dhNearPlane", "dhRenderDistance",
                "dhProjection", "dhProjectionInverse", "dhPreviousProjection")) {
            assertEquals("DistantHorizons", ProviderUniforms.providerOf(name), name);
        }
    }

    @Test
    void colorwheelAndVoxyNamesClassify() {
        assertEquals("Colorwheel", ProviderUniforms.providerOf("clrwl_cameraPos"));
        assertEquals("Colorwheel", ProviderUniforms.providerOf("clrwl_viewProjection"));
        assertEquals("Voxy", ProviderUniforms.providerOf("vxProj"));
        assertEquals("Voxy", ProviderUniforms.providerOf("vxProjInv"));
        assertEquals("Voxy", ProviderUniforms.providerOf("vxRenderDistance"));
        assertEquals("Voxy", ProviderUniforms.providerOf("vxProjPrev"));
    }

    @Test
    void lookalikesDoNotClassify() {
        // Not providers: a bare dh1/dhx (no separator or uppercase), an
        // ordinary builtin, a custom-pack name that merely starts with v.
        assertNull(ProviderUniforms.providerOf("dhx"));
        assertNull(ProviderUniforms.providerOf("dh"));
        assertNull(ProviderUniforms.providerOf("vx"));
        assertNull(ProviderUniforms.providerOf("viewHeight"));
        assertNull(ProviderUniforms.providerOf("skyColor"));
        assertNull(ProviderUniforms.providerOf("dh1"), "lowercase third char is not a dh* uniform");
        assertNull(ProviderUniforms.providerOf("vxvoxel"), "lowercase third char is not a vx* uniform");
    }

    @Test
    void groupingPreservesHarvestOrder() {
        Map<String, List<String>> grouped = ProviderUniforms.groupByProvider(List.of(
                "vxProj", "mysteryUniform", "dhFarPlane", "clrwl_fog", "vxProjInv", "dhNearPlane"));
        assertEquals(List.of("dhFarPlane", "dhNearPlane"), grouped.get("DistantHorizons"));
        assertEquals(List.of("clrwl_fog"), grouped.get("Colorwheel"));
        assertEquals(List.of("vxProj", "vxProjInv"), grouped.get("Voxy"));
        assertTrue(grouped.values().stream().noneMatch(l -> l.contains("mysteryUniform")));
    }
}
