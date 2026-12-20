package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.shader.features.FeatureFlags;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.model.InternalTextureFormat;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PackCompilerCapabilitiesAndFeaturesTest {

    @Test
    void reportsHonestVulkan13Capabilities() {
        PackCompilerCapabilities caps = PackCompilerCapabilities.DEFAULT_VULKAN_13;
        assertTrue(caps.supportsCompute());
        assertTrue(caps.supportsSSBO());
        assertTrue(caps.supportsImageLoadStore());
        assertTrue(caps.supportsBufferBlending());
        assertFalse(caps.supportsTesselation());
        assertEquals(450, caps.maxGlslVersion());

        assertTrue(FeatureFlags.COMPUTE_SHADERS.isUsable(caps));
        assertTrue(FeatureFlags.SSBO.isUsable(caps));
        assertTrue(FeatureFlags.CUSTOM_IMAGES.isUsable(caps));
        assertTrue(FeatureFlags.PER_BUFFER_BLENDING.isUsable(caps));
        assertFalse(FeatureFlags.TESSELLATION_SHADERS.isUsable(caps));
        assertFalse(FeatureFlags.UNKNOWN.isUsable(caps));
    }

    @Test
    void unimplementedFeatureFlagsStayUnusableUnderAnyCapabilities() {
        // Complementary audit INT-06: these two flags name implementations
        // Facet does not have (HW comparison samplers, a tessellation compile
        // path). They must stay unusable -
        // and report as engine-unsupported - even under a capabilities record
        // granting every hardware bit, so ShaderPack never publishes their
        // IRIS_FEATURE_* macros. (BLOCK_EMISSION_ATTRIBUTE left this set with
        // the hunt L-I at_midBlock supply; see below. REVERSED_CULLING left it
        // with the shadow.culling consumption wiring: the SAFE_ZONE execution
        // form now exists at the terrain culling seat,
        // PACK-TOGGLES-WIRE-FIX-2026-12-01.)
        PackCompilerCapabilities allCapable = new PackCompilerCapabilities(
                true, true, true, true, true, true, 450, 8, 8, 8, true, true);
        for (FeatureFlags flag : List.of(
                FeatureFlags.SEPARATE_HARDWARE_SAMPLERS,
                FeatureFlags.TESSELLATION_SHADERS)) {
            assertFalse(flag.isUsable(allCapable), flag.name());
            assertFalse(flag.isUsable(PackCompilerCapabilities.DEFAULT_VULKAN_13), flag.name());
            assertTrue(FeatureFlags.isInvalid(flag.name(), allCapable), flag.name());
            assertEquals("Unsupported by Facet shader engine",
                    FeatureFlags.getInvalidStatus(List.of(flag), allCapable), flag.name());
        }
        // Reversed culling has its execution form now, so the flag is usable
        // wherever the engine runs and is not reported invalid.
        assertTrue(FeatureFlags.REVERSED_CULLING.isUsable(allCapable));
        assertTrue(FeatureFlags.REVERSED_CULLING.isUsable(
                PackCompilerCapabilities.DEFAULT_VULKAN_13));
        assertFalse(FeatureFlags.isInvalid(FeatureFlags.REVERSED_CULLING.name(), allCapable));
        // The flags tied to real capability seats keep working.
        assertTrue(FeatureFlags.COMPUTE_SHADERS.isUsable(allCapable));
        assertTrue(FeatureFlags.SSBO.isUsable(allCapable));
        assertTrue(FeatureFlags.CUSTOM_IMAGES.isUsable(allCapable));
        assertTrue(FeatureFlags.PER_BUFFER_BLENDING.isUsable(allCapable));
        // at_midBlock is supplied by the terrain fetch column (hunt L-I), so
        // the emission attribute flag is usable wherever the SSBO seat is.
        assertTrue(FeatureFlags.BLOCK_EMISSION_ATTRIBUTE.isUsable(allCapable));
        assertTrue(FeatureFlags.BLOCK_EMISSION_ATTRIBUTE.isUsable(
                PackCompilerCapabilities.DEFAULT_VULKAN_13));
        assertFalse(FeatureFlags.isInvalid(FeatureFlags.BLOCK_EMISSION_ATTRIBUTE.name(), allCapable));
    }

    @Test
    void hardwareSplitFlagsReportUnsupportedOnThisDeviceNotByEngine() {
        // #2785 ruling: a flag the engine supplies but this device cannot must
        // say so on the device axis. The aggregate used to say "Unsupported by
        // Vulkan device hardware", and a mixed list never said which flag was
        // which axis.
        PackCompilerCapabilities noCompute = new PackCompilerCapabilities(
                false, true, true, true, false, true, 450, 8, 8, 8, true, true);
        assertFalse(FeatureFlags.COMPUTE_SHADERS.isUsable(noCompute));
        assertEquals("Unsupported on this device",
                FeatureFlags.COMPUTE_SHADERS.getSupportStatus(noCompute));
        assertEquals("Unsupported on this device",
                FeatureFlags.getInvalidStatus(List.of(FeatureFlags.COMPUTE_SHADERS), noCompute));
        assertEquals("Unsupported by Facet shader engine and unsupported on this device",
                FeatureFlags.getInvalidStatus(
                        List.of(FeatureFlags.SEPARATE_HARDWARE_SAMPLERS, FeatureFlags.COMPUTE_SHADERS),
                        noCompute));
        assertNull(FeatureFlags.COMPUTE_SHADERS.getSupportStatus(
                PackCompilerCapabilities.DEFAULT_VULKAN_13));
        // Engine precedence: tessellation is engine-unsupported on any device,
        // so default caps (tessellation bit also false) must not double-count
        // it as a device limitation a different GPU could cure.
        assertEquals("Unsupported by Facet shader engine",
                FeatureFlags.TESSELLATION_SHADERS.getSupportStatus(
                        PackCompilerCapabilities.DEFAULT_VULKAN_13));
        assertEquals("Unsupported by Facet shader engine",
                FeatureFlags.getInvalidStatus(List.of(FeatureFlags.TESSELLATION_SHADERS),
                        PackCompilerCapabilities.DEFAULT_VULKAN_13));
    }

    @Test
    void geometryShaderReflectsMeasuredDeviceFeature() {
        PackCompilerCapabilities withGeom = PackCompilerCapabilities.forDevice(true);
        PackCompilerCapabilities withoutGeom = PackCompilerCapabilities.forDevice(false);
        assertTrue(withGeom.supportsGeometryShader());
        assertFalse(withoutGeom.supportsGeometryShader());
    }

    @Test
    void normalisesLegacyTessellationSpellingAndInvalidStatus() {
        assertEquals(FeatureFlags.TESSELLATION_SHADERS, FeatureFlags.getValue("TESSELATION_SHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("NON_EXISTENT_FLAG"));
        assertNotNull(FeatureFlags.getInvalidStatus(List.of(FeatureFlags.TESSELLATION_SHADERS),
                PackCompilerCapabilities.DEFAULT_VULKAN_13));
        assertNull(FeatureFlags.getInvalidStatus(List.of(FeatureFlags.COMPUTE_SHADERS, FeatureFlags.SSBO),
                PackCompilerCapabilities.DEFAULT_VULKAN_13));
    }

    @Test
    void mapsInternalTextureFormatsToColorRenderableVkFormats() {
        assertEquals(InternalTextureFormat.RGBA8, InternalTextureFormat.RGB8.getColorRenderableFallback());
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UNORM, InternalTextureFormat.RGB8.getVkFormat());
        assertEquals(VK10.VK_FORMAT_R16G16B16A16_SFLOAT, InternalTextureFormat.RGBA16F.getVkFormat());
        assertEquals(VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32, InternalTextureFormat.R11F_G11F_B10F.getVkFormat());
    }
}
