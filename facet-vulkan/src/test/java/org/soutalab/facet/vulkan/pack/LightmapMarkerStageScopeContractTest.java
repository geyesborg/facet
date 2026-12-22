package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A lightmap marker declared for one stage
 * ({@code texture.composite.lm=minecraft:dynamic/lightmap_1}) was recorded
 * in one flat name set, so it answered every stage using that name, and a
 * stage-less same-name texture shadowed it in its own stage (customForStage
 * was consulted before the marker). The executor seats need a GPU device to
 * exercise directly, so - the house pattern for such seats - this pins the
 * code shape that is the contract: stage markers are stored per stage and
 * resolution consults declarations narrowest-first (stage texture, stage
 * marker, stage-less texture, stage-less marker) in both image branches.
 */
class LightmapMarkerStageScopeContractTest {

    private static String readRepoFile(String relative) throws IOException {
        Path path = Path.of(relative);
        for (int i = 0; i < 6 && !Files.exists(path); i++) {
            path = Path.of("..").resolve(path);
        }
        if (!Files.exists(path)) {
            throw new IOException("repo file not found from the working directory: " + relative);
        }
        return Files.readString(path);
    }

    @Test
    void stageMarkersAreStoredPerStage() throws IOException {
        String textures = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackTextures.java");
        assertTrue(textures.contains("stageLightmapMarkerNames"),
                "stage lightmap markers must be held per stage, not flattened");
        assertTrue(textures.contains(
                        "stageLightmapMarkerNames.computeIfAbsent(stage"),
                "a stage declaration must record its marker in that stage's set");
        assertTrue(textures.contains("boolean isStageLightmapMarker("),
                "the executor must be able to ask for one stage's marker only");
    }

    @Test
    void resolutionConsultsDeclarationsNarrowestFirst() throws IOException {
        String executor = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int imageWriteStart = executor.indexOf("private PackDescriptorManager.Write imageWrite(");
        assertTrue(imageWriteStart >= 0);
        String imageWrite = executor.substring(imageWriteStart);
        for (String branch : new String[]{"SAMPLED_IMAGE", "COMBINED"}) {
            int at = branch.equals("COMBINED")
                    ? imageWrite.indexOf("textures.stageCustom(textureStage, name)",
                            imageWrite.indexOf("SAMPLED_IMAGE") + 1)
                    : imageWrite.indexOf("SAMPLED_IMAGE");
            assertTrue(at >= 0, branch);
            String slice = imageWrite.substring(at);
            int stageCustom = slice.indexOf("textures.stageCustom(textureStage, name)");
            int stageMarker = slice.indexOf("textures.isStageLightmapMarker(textureStage, name)");
            int flatCustom = slice.indexOf("textures.custom(name)");
            int flatMarker = slice.indexOf("textures.isLightmapMarker(name)");
            assertTrue(stageCustom >= 0 && stageMarker > stageCustom
                            && flatCustom > stageMarker && flatMarker > flatCustom,
                    branch + " precedence must be stage texture, stage marker, "
                            + "stage-less texture, stage-less marker");
        }
        assertTrue(imageWrite.contains("textures.isLightmapMarker(textureStage, name)"),
                "the fallback census must classify by the resolving stage's marker");
    }
}
