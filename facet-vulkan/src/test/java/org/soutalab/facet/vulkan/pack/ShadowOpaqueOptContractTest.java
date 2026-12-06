package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.NamedDescriptorBinding;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PR-A execution contract tests:
 * <ol>
 *   <li>{@code SHADOW_SOLID}/{@code SHADOW_CUTOUT} constant-folding of {@code entityId = -1}
 *       and {@code currentRenderedItemId = -1} eliminates {@code OpKill} /
 *       {@code OpDemoteToHelperInvocation} from {@code SHADOW_SOLID} SPIR-V while preserving
 *       the frame UBO layout and Lane 2 catalog {@code shadow} discards.</li>
 *   <li>Pack-wide unread {@code shadowcolor*} MRTs are rewritten to
 *       {@code LoadOp.DONT_CARE} / {@code StoreOp.DONT_CARE} while leaving any read
 *       {@code shadowcolor*} target untouched.</li>
 *   <li>{@code BARRIER_SHADOW_TO_GBUFFER} omits {@code COMPUTE_SHADER_BIT} and
 *       {@code SHADER_WRITE_BIT} when no {@code ComputeStage.SHADOW} exists, and keeps
 *       them when {@code shadowcomp.csh} exists.</li>
 *   <li>Shadow-only {@code clear=true} custom images (e.g. {@code voxel_img}) are preserved
 *       (clear suppressed) on shadow-reuse frames while shared {@code clear=true} images
 *       still clear.</li>
 * </ol>
 */
class ShadowOpaqueOptContractTest {

    /** SPIR-V opcodes that disable hardware Early-Z in fragment shaders. */
    private static final int SPV_OP_KILL = 252;
    private static final int SPV_OP_DEMOTE_TO_HELPER_INVOCATION_EXT = 5380;
    private static final int SPV_OP_DEMOTE_TO_HELPER_INVOCATION_CORE = 241;

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D texture;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(texture, texcoord);
            }
            """;

    private static final String TERRAIN_READS_SHADOWCOLOR0_FSH = """
            #version 120
            uniform sampler2D texture;
            uniform sampler2D shadowcolor0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(texture, texcoord) * texture2D(shadowcolor0, texcoord);
            }
            """;

    private static final String SHADOW_WITH_ENTITY_AND_ITEM_DISCARD_FSH = """
            #version 120
            uniform sampler2D tex;
            uniform int entityId;
            uniform int currentRenderedItemId;
            varying vec2 texcoord;
            void main() {
                vec4 color = texture2D(tex, texcoord);
                if (entityId > 0) {
                    if (color.a < 0.5) discard;
                }
                if (currentRenderedItemId == 45124 || currentRenderedItemId == 45125) {
                    discard;
                }
                /* DRAWBUFFERS:01 */
                gl_FragData[0] = color;
                gl_FragData[1] = vec4(1.0);
            }
            """;

    private static final String POST_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    private static final String SHADOWCOMP_CSH = """
            #version 430 compatibility
            layout (local_size_x = 8, local_size_y = 8, local_size_z = 1) in;
            uniform sampler2D shadowcolor0;
            layout (rgba8) uniform writeonly image2D colortex1;
            void main() {
                ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                imageStore(colortex1, p, texelFetch(shadowcolor0, p, 0));
            }
            """;

    private static boolean hasFragmentDiscardOpcode(int[] spirvWords) {
        assertNotNull(spirvWords);
        assertTrue(spirvWords.length >= 5, "valid SPIR-V header");
        int i = 5;
        while (i < spirvWords.length) {
            int word = spirvWords[i];
            int opcode = word & 0xFFFF;
            int wordCount = (word >>> 16) & 0xFFFF;
            assertTrue(wordCount > 0, "valid SPIR-V instruction word count at " + i);
            if (opcode == SPV_OP_KILL
                    || opcode == SPV_OP_DEMOTE_TO_HELPER_INVOCATION_EXT
                    || opcode == SPV_OP_DEMOTE_TO_HELPER_INVOCATION_CORE) {
                return true;
            }
            i += wordCount;
        }
        return false;
    }

    private static Path writeShadowPack(Path dir, String terrainFsh, boolean withShadowCompCsh) throws IOException {
        Path shaders = dir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), SHADOW_WITH_ENTITY_AND_ITEM_DISCARD_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), terrainFsh, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), POST_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        if (withShadowCompCsh) {
            Files.writeString(shaders.resolve("shadowcomp.csh"), SHADOWCOMP_CSH, StandardCharsets.UTF_8);
        }
        return shaders;
    }

    @Test
    void shadowSolidEliminatesKillOpcodesViaConstantFoldingWhilePreservingUboAndCatalog(@TempDir Path tempDir)
            throws IOException {
        Path shaders = writeShadowPack(tempDir, TERRAIN_FSH, false);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            TerrainStageProgram shadowSolid = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.SHADOW_SOLID).orElseThrow();
            assertFalse(hasFragmentDiscardOpcode(shadowSolid.spirv().fragmentWords()),
                    "SHADOW_SOLID SPIR-V must have zero OpKill/OpDemoteToHelperInvocation after constant-folding entityId/currentRenderedItemId to -1");

            TerrainStageProgram shadowCutout = compiled.terrainPrograms()
                    .programFor(TerrainPassKind.SHADOW_CUTOUT).orElseThrow();
            assertTrue(hasFragmentDiscardOpcode(shadowCutout.spirv().fragmentWords()),
                    "SHADOW_CUTOUT must still keep its alpha-test discard");

            var catalogShadow = compiled.nonTerrainPrograms().program("shadow").orElseThrow();
            assertTrue(hasFragmentDiscardOpcode(catalogShadow.spirv().fragmentWords()),
                    "Lane 2 catalog shadow program must preserve entityId/currentRenderedItemId discards");

            // Frame UBO layout must remain unchanged (entityId and currentRenderedItemId still present).
            var layout = compiled.executionPlan().uniformLayout();
            assertTrue(layout.fieldNamed("entityId").isPresent(), "entityId must stay in frame UBO layout");
            assertTrue(layout.fieldNamed("currentRenderedItemId").isPresent(),
                    "currentRenderedItemId must stay in frame UBO layout");
        }
    }

    @Test
    void shadowOpaqueEarlyZKillSwitchDisablesConstantFolding(@TempDir Path tempDir) throws IOException {
        Path shaders = writeShadowPack(tempDir, TERRAIN_FSH, false);
        String prev = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY, "facet.vulkan.shadowOpaqueEarlyZ=0");
            FacetPackCompiler compiler = new FacetPackCompiler();
            try (CompiledShaderPack compiled = compiler.compile(
                    shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
                TerrainStageProgram shadowSolid = compiled.terrainPrograms()
                        .programFor(TerrainPassKind.SHADOW_SOLID).orElseThrow();
                assertTrue(hasFragmentDiscardOpcode(shadowSolid.spirv().fragmentWords()),
                        "disabling facet.vulkan.shadowOpaqueEarlyZ must restore entityId/itemId discards in SHADOW_SOLID");
            }
        } finally {
            if (prev == null) {
                System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            } else {
                System.setProperty(FacetDebugFlags.PROBES_PROPERTY, prev);
            }
        }
    }

    @Test
    void unreadShadowColorTargetsAreElidedWhileReadTargetsStayIntact(@TempDir Path tempDir) throws IOException {
        // Pack A: neither shadowcolor0 nor shadowcolor1 is read anywhere.
        Path shadersUnread = writeShadowPack(tempDir.resolve("unread"), TERRAIN_FSH, false);
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shadersUnread, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            Set<String> dead = PackFrameExecutor.findUnreadShadowColorTargets(
                    compiled.executionPlan(), compiled.namedBindings());
            assertEquals(Set.of("shadowcolor0", "shadowcolor1"), dead);

            ActiveRenderTargets clear = new ActiveRenderTargets(
                    List.of(
                            new ActiveRenderTargets.RenderTargetView(1L, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                                    ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE),
                            new ActiveRenderTargets.RenderTargetView(2L, VK10.VK_FORMAT_R8G8B8A8_UNORM,
                                    ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE)),
                    new ActiveRenderTargets.RenderTargetView(3L, VK10.VK_FORMAT_D32_SFLOAT,
                            ActiveRenderTargets.LoadOp.CLEAR, ActiveRenderTargets.StoreOp.STORE),
                    2048, 2048);
            ActiveRenderTargets elided = PackAttachments.discardUnusedColorAttachments(
                    clear, List.of("shadowtex0", "shadowcolor0", "shadowcolor1"), dead);
            for (ActiveRenderTargets.RenderTargetView color : elided.colorAttachments()) {
                assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, color.loadOp());
                assertEquals(ActiveRenderTargets.StoreOp.DONT_CARE, color.storeOp());
            }
            assertEquals(ActiveRenderTargets.LoadOp.CLEAR, elided.depthAttachment().loadOp());
            assertEquals(ActiveRenderTargets.StoreOp.STORE, elided.depthAttachment().storeOp());
        }

        // Pack B: gbuffers_terrain reads shadowcolor0, while shadowcolor1 is unread.
        Path shadersPartial = writeShadowPack(tempDir.resolve("partial"), TERRAIN_READS_SHADOWCOLOR0_FSH, false);
        try (CompiledShaderPack compiled = compiler.compile(
                shadersPartial, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            Set<String> dead = PackFrameExecutor.findUnreadShadowColorTargets(
                    compiled.executionPlan(), compiled.namedBindings());
            assertEquals(Set.of("shadowcolor1"), dead,
                    "read shadowcolor0 must never be elided; only unread shadowcolor1 may be elided");
        }
    }

    @Test
    void shadowToGBufferBarrierOmitsComputeBitsWhenNoShadowComputeExists(@TempDir Path tempDir) throws IOException {
        FacetPackCompiler compiler = new FacetPackCompiler();

        // Graphics-only shadow pack (no shadowcomp.csh): GBuffer entry barrier omits COMPUTE_SHADER_BIT & SHADER_WRITE_BIT.
        Path graphicsOnly = writeShadowPack(tempDir.resolve("gfx"), TERRAIN_FSH, false);
        try (CompiledShaderPack compiled = compiler.compile(
                graphicsOnly, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            PackExecutionPlan.OrderedPass.GBufferPass gbuffers = compiled.executionPlan().passes().stream()
                    .filter(PackExecutionPlan.OrderedPass.GBufferPass.class::isInstance)
                    .map(PackExecutionPlan.OrderedPass.GBufferPass.class::cast)
                    .filter(p -> !p.translucent())
                    .findFirst().orElseThrow();
            PackExecutionPlan.BarrierSpec barrier = gbuffers.barrier();
            assertEquals(0L, barrier.srcStageMask() & VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
                    "graphics-only shadow->gbuffer barrier must omit COMPUTE_SHADER_BIT");
            assertEquals(0L, barrier.srcAccessMask() & VK13.VK_ACCESS_2_SHADER_WRITE_BIT,
                    "graphics-only shadow->gbuffer barrier must omit SHADER_WRITE_BIT");
            assertTrue((barrier.srcStageMask() & VK13.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT) != 0L,
                    "graphics-only shadow->gbuffer barrier must still cover shadow depth writes");
            assertEquals(VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, barrier.dstStageMask());
        }

        // Pack WITH shadowcomp.csh: GBuffer entry barrier retains COMPUTE_SHADER_BIT & SHADER_WRITE_BIT.
        Path withCompute = writeShadowPack(tempDir.resolve("comp"), TERRAIN_FSH, true);
        try (CompiledShaderPack compiled = compiler.compile(
                withCompute, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            PackExecutionPlan.OrderedPass.GBufferPass gbuffers = compiled.executionPlan().passes().stream()
                    .filter(PackExecutionPlan.OrderedPass.GBufferPass.class::isInstance)
                    .map(PackExecutionPlan.OrderedPass.GBufferPass.class::cast)
                    .filter(p -> !p.translucent())
                    .findFirst().orElseThrow();
            PackExecutionPlan.BarrierSpec barrier = gbuffers.barrier();
            assertTrue((barrier.srcStageMask() & VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT) != 0L,
                    "shadow->gbuffer barrier with shadowcomp.csh must include COMPUTE_SHADER_BIT");
            assertTrue((barrier.srcAccessMask() & VK13.VK_ACCESS_2_SHADER_WRITE_BIT) != 0L,
                    "shadow->gbuffer barrier with shadowcomp.csh must include SHADER_WRITE_BIT");
        }
    }

    @Test
    void shadowOnlyClearCustomImagesAreIdentifiedAndSkippedOnReuseFrames() {
        var voxelImg = new PackExecutionPlan.CustomImageSpec(
                "voxel_img", "voxel_sampler",
                VK10.VK_FORMAT_R8_UINT, 192, 96, 192,
                true, 0.0f, 0.0f,
                PackExecutionPlan.CustomImageSpec.Dimensionality.THREE);
        var floodfillImg = new PackExecutionPlan.CustomImageSpec(
                "floodfill_img", "floodfill_sampler",
                VK10.VK_FORMAT_R16G16B16A16_SFLOAT, 192, 96, 192,
                false, 0.0f, 0.0f,
                PackExecutionPlan.CustomImageSpec.Dimensionality.THREE);
        var sharedClearImg = new PackExecutionPlan.CustomImageSpec(
                "shared_img", "shared_sampler",
                VK10.VK_FORMAT_R32_UINT, 0, 0, 1,
                true, 1.0f, 1.0f,
                PackExecutionPlan.CustomImageSpec.Dimensionality.TWO);

        Map<String, List<NamedDescriptorBinding>> bindings = Map.of(
                "terrain:SHADOW_SOLID", List.of(
                        new NamedDescriptorBinding("voxel_img", 0, DescriptorBindingPlan.Kind.STORAGE_IMAGE, false, "uimage3D"),
                        new NamedDescriptorBinding("shared_img", 1, DescriptorBindingPlan.Kind.STORAGE_IMAGE, false, "uimage2D")),
                "shadowcomp", List.of(
                        new NamedDescriptorBinding("voxel_sampler", 0, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, false, "usampler3D"),
                        new NamedDescriptorBinding("floodfill_img", 1, DescriptorBindingPlan.Kind.STORAGE_IMAGE, false, "image3D")),
                "composite0", List.of(
                        new NamedDescriptorBinding("shared_img", 0, DescriptorBindingPlan.Kind.STORAGE_IMAGE, false, "uimage2D")));

        Set<String> shadowOnly = PackFrameExecutor.findShadowOnlyClearCustomImages(
                List.of(voxelImg, floodfillImg, sharedClearImg), bindings);
        assertEquals(Set.of("voxel_img"), shadowOnly,
                "only clear=true custom images written exclusively by ShadowPass belong in shadowOnlyClearCustomImages");

        // Render frame: clear both clear=true images, never clear clear=false images.
        assertTrue(PackCustomImages.shouldClearFrameImage(voxelImg, Set.of()));
        assertFalse(PackCustomImages.shouldClearFrameImage(floodfillImg, Set.of()));
        assertTrue(PackCustomImages.shouldClearFrameImage(sharedClearImg, Set.of()));

        // Shadow reuse frame: preserve voxel_img, still clear shared_img.
        assertFalse(PackCustomImages.shouldClearFrameImage(voxelImg, shadowOnly));
        assertFalse(PackCustomImages.shouldClearFrameImage(floodfillImg, shadowOnly));
        assertTrue(PackCustomImages.shouldClearFrameImage(sharedClearImg, shadowOnly));
    }
}
