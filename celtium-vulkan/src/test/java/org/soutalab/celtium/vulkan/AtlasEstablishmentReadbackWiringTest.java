package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the atlas establishment readback: the trigger sits after the
 * establishment supply on the atlas seat (so the readback measures the established state,
 * not an upload), the gate is the one property read in the instrument class (default off -
 * no other call site can fire it), and the mirror exposes the per-level readback the
 * instrument consumes. The mechanism itself is device-bound, so - like
 * {@link TextureCensusWiringTest} - these pins are by source shape.
 */
class AtlasEstablishmentReadbackWiringTest {

    private static final String READBACK =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/AtlasEstablishmentReadback.java";
    private static final String TEXTURE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java";
    private static final String READ_SIDE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void triggerSitsAfterTheEstablishmentSupplyOnTheAtlasSeat() throws IOException {
        String readSide = read(READ_SIDE);
        int establish = readSide.indexOf("funnel.celtium$establishAtlasImage(atlasId, image, \"atlas\");");
        int trigger = readSide.indexOf("AtlasEstablishmentReadback.onAtlasEstablished(image, atlasId,");
        assertTrue(establish >= 0, "the establishment call is present");
        assertTrue(trigger > establish,
                "the readback trigger runs after the establishment supply, on the established mirror");
    }

    @Test
    void gateIsTheInstrumentsOwnProperty() throws IOException {
        String readback = read(READBACK);
        assertTrue(readback.contains("System.getProperty(\"celtium.vulkan.atlasReadback\")"),
                "the instrument is gated by its own property, unset by default");
        assertTrue(readback.contains("if (!enabled() || image == null || image.image() == 0L)"),
                "the entry returns before any device work while the gate is off");
    }

    @Test
    void mirrorExposesThePerLevelReadbackSurface() throws IOException {
        String texture = read(TEXTURE);
        assertTrue(texture.contains("java.nio.ByteBuffer celtium$readLevel(int level)"),
                "any level can be read back, not only level 0");
        assertTrue(texture.contains("int celtium$levelLayout(int level)"), "per-level layout is exposed");
        assertTrue(texture.contains("long celtium$levelWrites(int level)"), "per-level write count is exposed");
        assertTrue(texture.contains("long celtium$generation()"), "the one-shot generation key is exposed");
    }
}
