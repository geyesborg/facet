package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 29(b) re-separation instruments: the hand pin's pair reaches the display-list
 * replay residual (FACET_DLREC_BRIGHT reads (0,240) by night and by day) yet the gun
 * texel does not move, and the gun batch never takes the Lane 2 ITEM path
 * (itemLightmapOnlyGroups=0 in the acceptance leg), so the seat is downstream of the
 * pin, inside the FFP draw's unit-1 term. FACET_FFP_LIGHTMAP names that term's inputs
 * at the draw - unit 1 enabled/bound, the tex-env mode and constant alpha, the resident
 * coordinate pair, and the texture matrix - so one leg separates a disabled or unbound
 * unit, a combine that zeroes the term, and a matrix that misses the 16x16 from the
 * light-map content itself. The census is value-change capped, like the other
 * FACET_DLREC_* instruments, and only runs for draws without a vertex lightmap, the
 * family whose shading reads the resident pair.
 */
class FfpLightmapCensusContractTest {

    private static String shaderManager() throws IOException {
        Path[] candidates = {
                Paths.get("facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java"),
                Paths.get("src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java"),
                Paths.get("../facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java"),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    @Test
    void censusRunsOnlyForBrightnessLessDraws() throws IOException {
        String source = shaderManager();
        int preDraw = source.indexOf("public void preDraw(boolean hasColor");
        assertTrue(preDraw >= 0, "the FFP preDraw seat was not found");
        int gate = source.indexOf("if (!hasLightmap)", preDraw);
        int call = source.indexOf("noteFfpLightmapState();", preDraw);
        assertTrue(gate > preDraw && call > gate,
                "the census is gated on the draw carrying no vertex lightmap");
    }

    @Test
    void censusNamesTheWholeUnitOneTerm() throws IOException {
        String source = shaderManager();
        int seat = source.indexOf("private static void noteFfpLightmapState()");
        assertTrue(seat >= 0, "the census helper was not found");
        String body = source.substring(seat, source.indexOf("public void preDraw", seat));
        assertTrue(body.contains("getTextureUnitStates(1).isEnabled()"),
                "the census reads unit 1's enable, the fragment key's gate");
        assertTrue(body.contains("getTextureUnitBindings(1).getBinding()"),
                "the census reads unit 1's binding, the other half of the gate");
        assertTrue(body.contains("env.envColorA"),
                "the census reads the tex-env constant alpha, the INTERPOLATE factor");
        assertTrue(body.contains("getLastBrightnessX()") && body.contains("getLastBrightnessY()"),
                "the census reads the resident coordinate pair the draw shades with");
        assertTrue(body.contains("matrix.m00()") && body.contains("matrix.m30()"),
                "the census reads the texture matrix that maps the pair onto the 16x16");
        assertTrue(body.contains("FACET_FFP_LIGHTMAP"),
                "the census prints under its instrument name");
        assertTrue(body.contains("FFP_LIGHTMAP_PRINT_LIMIT"),
                "the census is capped like the other FACET_DLREC_* instruments");
    }
}
