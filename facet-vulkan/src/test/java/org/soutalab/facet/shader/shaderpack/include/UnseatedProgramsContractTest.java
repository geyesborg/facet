package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.collect.ImmutableList;

/**
 * Accepted proposal #3845, slice 1: program files whose provider has no
 * render pass on MC 1.12.2 (dh, clrwl and vx programs) and unknown program stems
 * are named in one load-time census line per directory instead of being
 * silently dropped. dh_* stems are enumeration candidates today, so they
 * must still be listed, exactly once; seated stems, includes, properties
 * and folders named like sources stay unlisted.
 */
class UnseatedProgramsContractTest {

    @TempDir
    Path root;

    private static final ImmutableList<String> CANDIDATES = ImmutableList.of(
            "composite.fsh", "composite.vsh", "final.fsh", "gbuffers_terrain.fsh",
            "dh_terrain.fsh", "dh_terrain.vsh", "dh_water.fsh", "dh_generic.fsh",
            "dh_shadow.fsh");

    @Test
    void providerStemsGroupedSortedAndDeduplicated() {
        Map<String, List<String>> unseated = ShaderPackSourceNames.unseatedProgramStems(
                List.of("dh_water.fsh", "dh_terrain.vsh", "dh_terrain.fsh",
                        "clrwl_terrain.fsh", "vx_terrain.fsh", "vx_terrain.vsh"),
                CANDIDATES);
        assertEquals(List.of("DistantHorizons", "Colorwheel", "Voxy"),
                List.copyOf(unseated.keySet()));
        assertEquals(List.of("dh_terrain", "dh_water"), unseated.get("DistantHorizons"));
        assertEquals(List.of("clrwl_terrain"), unseated.get("Colorwheel"));
        assertEquals(List.of("vx_terrain"), unseated.get("Voxy"));
    }

    @Test
    void dhStemsListedOnceDespiteBeingCandidates() {
        Map<String, List<String>> unseated = ShaderPackSourceNames.unseatedProgramStems(
                List.of("dh_terrain.fsh", "dh_terrain.vsh", "dh_terrain.gsh",
                        "dh_terrain.tcs", "dh_terrain.tes", "dh_terrain.csh"),
                CANDIDATES);
        assertEquals(Map.of("DistantHorizons", List.of("dh_terrain")), unseated);
    }

    @Test
    void seatedStemsAndNonProgramsStayUnlisted() {
        Map<String, List<String>> unseated = ShaderPackSourceNames.unseatedProgramStems(
                List.of("composite.fsh", "composite.VSH", "final.fsh",
                        "gbuffers_terrain.fsh", "lib.glsl", "shaders.properties",
                        "texture.png", "notes.txt", ".fsh", "noextension"),
                CANDIDATES);
        assertTrue(unseated.isEmpty(), unseated.toString());
    }

    @Test
    void unknownStemsNamedAndExtensionCaseInsensitive() {
        Map<String, List<String>> unseated = ShaderPackSourceNames.unseatedProgramStems(
                List.of("mything.FSH", "other.vsh", "composite.fsh"),
                CANDIDATES);
        assertEquals(Map.of("unknown", List.of("mything", "other")), unseated);
    }

    @Test
    void censusLineFormat() {
        Map<String, List<String>> unseated = ShaderPackSourceNames.unseatedProgramStems(
                List.of("dh_terrain.fsh", "dh_water.fsh", "mything.fsh"),
                CANDIDATES);
        assertEquals("DistantHorizons [dh_terrain, dh_water]; unknown [mything]",
                ShaderPackSourceNames.formatUnseatedPrograms(unseated));
        assertEquals("", ShaderPackSourceNames.formatUnseatedPrograms(Map.of()));
    }

    @Test
    void enumerationUnchangedByCensus() throws IOException {
        Path dir = Files.createDirectories(root.resolve("shaders"));
        Files.writeString(dir.resolve("composite.fsh"), "");
        Files.writeString(dir.resolve("dh_terrain.fsh"), "");
        Files.writeString(dir.resolve("clrwl_terrain.fsh"), "");
        Files.createDirectories(dir.resolve("vx_terrain.fsh"));
        ImmutableList.Builder<AbsolutePackPath> starts = ImmutableList.builder();
        boolean any = ShaderPackSourceNames.findPresentSources(starts, root,
                AbsolutePackPath.fromAbsolutePath("/shaders"), CANDIDATES);
        assertTrue(any);
        List<String> names = starts.build().stream()
                .map(AbsolutePackPath::getPathString).toList();
        assertEquals(List.of("/shaders/composite.fsh", "/shaders/dh_terrain.fsh"), names);
    }
}
