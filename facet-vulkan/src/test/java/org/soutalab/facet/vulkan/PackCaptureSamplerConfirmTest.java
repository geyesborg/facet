package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.VK10;

/**
 * A mirror starts with a guessed clamp-to-edge sampler and learns the texture's recorded wrap and
 * filter on a sampling lookup. The shader pack's capture seats resolved their texture through the
 * bare {@code existing} lookup, which never consults the record, so a repeating texture first drawn
 * under a pack (the world border) stayed clamped. These run the lookup itself; without a device a
 * sampler rebuild throws, which is how the attempt is seen.
 */
class PackCaptureSamplerConfirmTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String MODEL_REPLAY =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ModelReplay.java";

    /** Distinct names per test: the parameter record is process-wide. */
    private static int nextGlTextureId = 986_300;

    @Test
    void aRepeatingTextureLeavesTheGuessedClampSampler() throws Exception {
        int name = nextGlTextureId++;
        recordRepeat(name);
        VulkanGlTexture mirror = VulkanGlTexture.uncreatedForTest();
        VulkanTextureRegistry registry = registryHolding(name, mirror);

        assertDoesNotThrow(() -> registry.existing(name), "the bare lookup leaves the sampler alone");
        assertThrows(RuntimeException.class, () -> registry.existingForSampling(name),
                "the sampling lookup sees the recorded GL_REPEAT and rebuilds the clamp sampler");
    }

    @Test
    void aSamplerThatAlreadyMatchesTheRecordIsKept() throws Exception {
        int name = nextGlTextureId++;
        recordRepeat(name);
        VulkanGlTexture mirror = VulkanGlTexture.uncreatedForTest();
        setAddressMode(mirror, "addressModeU");
        setAddressMode(mirror, "addressModeV");
        VulkanTextureRegistry registry = registryHolding(name, mirror);

        assertSame(mirror, registry.existingForSampling(name));
        assertSame(mirror, registry.existingForSampling(name));
    }

    @Test
    void anUnknownNameAnswersNullAndCreatesNothing() throws Exception {
        int name = nextGlTextureId++;
        VulkanTextureRegistry registry = registryHolding(name, VulkanGlTexture.uncreatedForTest());
        assertNull(registry.existingForSampling(nextGlTextureId++));
        assertEquals(1, entriesOf(registry).size());
    }

    /** The seats need a live frame to run, so their choice of lookup is pinned in the source. */
    @Test
    void theCaptureSeatsUseTheSamplingLookup() throws IOException {
        String recorder = Files.readString(findRepoFile(RECORDER));
        String model = Files.readString(findRepoFile(MODEL_REPLAY));
        assertEquals(2, recorder.split("textureRegistry\\.existingForSampling\\(boundTexture\\)", -1).length - 1);
        assertFalse(recorder.contains("textureRegistry.existing(boundTexture)"));
        assertEquals(1, model.split("textureRegistry\\.existingForSampling\\(texture\\)", -1).length - 1);
        assertFalse(model.contains("textureRegistry.existing(texture)"));
    }

    private static void recordRepeat(int name) {
        TextureParameterRecord parameters = VulkanTextureRegistry.captureStore().parameters();
        parameters.set(name, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT, "PackCaptureSamplerConfirmTest");
        parameters.set(name, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT, "PackCaptureSamplerConfirmTest");
    }

    private static void setAddressMode(VulkanGlTexture texture, String field) throws Exception {
        Field mode = VulkanGlTexture.class.getDeclaredField(field);
        mode.setAccessible(true);
        mode.set(texture, VK10.VK_SAMPLER_ADDRESS_MODE_REPEAT);
    }

    private static VulkanTextureRegistry registryHolding(int name, VulkanGlTexture mirror) throws Exception {
        VulkanTextureRegistry registry = TestInstances.allocate(VulkanTextureRegistry.class);
        Field entries = VulkanTextureRegistry.class.getDeclaredField("entries");
        entries.setAccessible(true);
        entries.set(registry, new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object>());
        Class<?> entryClass = Class.forName("org.soutalab.facet.vulkan.VulkanTextureRegistry$Entry");
        var constructor = entryClass.getDeclaredConstructor(
                int.class, int.class, int.class, VulkanGlTexture.class, int.class);
        constructor.setAccessible(true);
        entriesOf(registry).put(name, constructor.newInstance(name, 16, 16, mirror, 1));
        return registry;
    }

    @SuppressWarnings("unchecked")
    private static it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object> entriesOf(
            VulkanTextureRegistry registry) throws Exception {
        Field entries = VulkanTextureRegistry.class.getDeclaredField("entries");
        entries.setAccessible(true);
        return (it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Object>) entries.get(registry);
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        return Files.exists(direct) ? direct : Paths.get("..").resolve(repoRelative);
    }
}
