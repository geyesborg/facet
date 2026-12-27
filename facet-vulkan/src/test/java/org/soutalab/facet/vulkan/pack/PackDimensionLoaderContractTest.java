package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.shaderpack.ProgramSet;
import org.soutalab.facet.shader.shaderpack.discovery.ShaderpackDirectoryManager;
import org.soutalab.facet.shader.shaderpack.loading.ProgramId;
import org.soutalab.facet.shader.shaderpack.ProgramSource;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dimension/loader bundle (hunt L-O: R-203, R-204, R-216, C4-14):
 * <ul>
 *   <li>R-204 - a .zip pack activates through the shaders directory inside the
 *       archive (it used to fail activation outright);</li>
 *   <li>R-203 - the runtime follows dimension changes, recompiling only when
 *       the dimension resolves to a different shader folder, and the compiled
 *       pack records the dimension it was compiled for; a dimension whose
 *       folder fails to compile settles as COMPILE_FAILED with no pack
 *       active, the state the forge seat's failure bookkeeping keys on;</li>
 *   <li>R-216 - ProgramSet loads the dedicated solid/cutout shadow and terrain
 *       programs instead of silently falling back, and reads the shadow water
 *       program under its canonical {@code shadowwater} name;</li>
 *   <li>C4-14 - dimension.properties is preprocessed with the environment
 *       defines, so #if-guarded dimension mappings take effect.</li>
 * </ul>
 */
class PackDimensionLoaderContractTest {

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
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

    /** The minimal compilable pack file set, as name -> contents under shaders/. */
    private static Map<String, String> minimalPackFiles() {
        return Map.ofEntries(
                Map.entry("shadow.vsh", TERRAIN_VSH),
                Map.entry("shadow.fsh", TERRAIN_FSH),
                Map.entry("gbuffers_terrain.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_terrain.fsh", TERRAIN_FSH),
                Map.entry("gbuffers_water.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_water.fsh", TERRAIN_FSH),
                Map.entry("gbuffers_entities.vsh", POST_VSH),
                Map.entry("gbuffers_entities.fsh", TERRAIN_FSH),
                Map.entry("prepare.vsh", POST_VSH),
                Map.entry("prepare.fsh", POST_FSH),
                Map.entry("deferred.vsh", POST_VSH),
                Map.entry("deferred.fsh", POST_FSH),
                Map.entry("composite.vsh", POST_VSH),
                Map.entry("composite.fsh", POST_FSH),
                Map.entry("final.vsh", POST_VSH),
                Map.entry("final.fsh", POST_FSH));
    }

    private static Path writeFolderPack(Path packsRoot, String packName,
                                        Map<String, String> extraFiles) throws IOException {
        Path shaders = packsRoot.resolve(packName).resolve("shaders");
        Files.createDirectories(shaders);
        for (var entry : minimalPackFiles().entrySet()) {
            Files.writeString(shaders.resolve(entry.getKey()), entry.getValue(),
                    StandardCharsets.UTF_8);
        }
        for (var entry : extraFiles.entrySet()) {
            Path target = shaders.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8);
        }
        return shaders;
    }

    private static void writeZipPack(Path packsRoot, String packName) throws IOException {
        Path zipPath = packsRoot.resolve(packName);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            for (var entry : minimalPackFiles().entrySet()) {
                zip.putNextEntry(new ZipEntry("shaders/" + entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    @Test
    void zipPackActivatesThroughTheArchiveShadersDirectory(@TempDir Path packsRoot)
            throws IOException {
        writeZipPack(packsRoot, "zipped.zip");
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.activate("zipped.zip"),
                "a zip pack must compile through its in-archive shaders/ directory (R-204)");
        assertTrue(runtime.packActive());
        assertNotNull(runtime.compiledPack());
        runtime.deactivate();
    }

    @Test
    void folderPackStillActivates(@TempDir Path packsRoot) throws IOException {
        writeFolderPack(packsRoot, "foldered", Map.of());
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.activate("foldered"));
        assertEquals("overworld", runtime.compiledPack().dimensionName(),
                "an activation without a supplied dimension compiles for the overworld");
        runtime.deactivate();
    }

    @Test
    void deeplyNestedFolderPackIsListedValidAndActivates(@TempDir Path packsRoot)
            throws IOException {
        Path shaders = packsRoot.resolve("DeepPack")
                .resolve("backup").resolve("nested").resolve("shaders");
        Files.createDirectories(shaders);
        for (var entry : minimalPackFiles().entrySet()) {
            Files.writeString(shaders.resolve(entry.getKey()), entry.getValue(),
                    StandardCharsets.UTF_8);
        }

        ShaderpackDirectoryManager manager = new ShaderpackDirectoryManager(packsRoot);
        assertTrue(manager.enumerate().contains("DeepPack"),
                "a deep nested root must be listed");
        assertTrue(manager.isValidShaderpack(packsRoot.resolve("DeepPack")));
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.isPackValid("DeepPack"));
        assertTrue(runtime.activate("DeepPack"),
                "a root the manager lists valid must activate, not land COMPILE_FAILED");
        assertTrue(runtime.packActive());
        runtime.deactivate();
    }

    @Test
    void deeplyNestedZipPackIsListedValidAndActivates(@TempDir Path packsRoot)
            throws IOException {
        Path zipPath = packsRoot.resolve("DeepZip.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            for (var entry : minimalPackFiles().entrySet()) {
                zip.putNextEntry(new ZipEntry("backup/nested/shaders/" + entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }

        ShaderpackDirectoryManager manager = new ShaderpackDirectoryManager(packsRoot);
        assertTrue(manager.enumerate().contains("DeepZip.zip"));
        assertTrue(manager.isValidShaderpack(zipPath));
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.isPackValid("DeepZip.zip"));
        assertTrue(runtime.activate("DeepZip.zip"));
        assertTrue(runtime.packActive());
        runtime.deactivate();
    }

    @Test
    void dimensionSwitchRecompilesOnlyWhenTheFolderChanges(@TempDir Path packsRoot)
            throws IOException {
        writeFolderPack(packsRoot, "dimmed", Map.of(
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", TERRAIN_FSH));
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.activate("dimmed"));
        assertEquals("overworld", runtime.activeDimensionName());

        // The nether resolves to the legacy world-1 folder, which exists in this
        // pack: the pack must be recompiled for it.
        assertTrue(runtime.noteDimension("minecraft:the_nether"),
                "a dimension resolving to another folder must recompile (R-203)");
        assertEquals("minecraft:the_nether", runtime.activeDimensionName());
        assertEquals("minecraft:the_nether", runtime.compiledPack().dimensionName());

        // Same dimension again: nothing to do.
        assertFalse(runtime.noteDimension("minecraft:the_nether"));

        // An unmapped dimension resolves to the base shaders, the same folder
        // the overworld compiles from - but the active dimension is the nether
        // here, so this one DOES change the folder and recompiles back.
        assertTrue(runtime.noteDimension("mod:unmapped"));
        assertEquals("mod:unmapped", runtime.activeDimensionName());

        // From the base folder, another base-resolving dimension changes
        // nothing: no recompile.
        assertFalse(runtime.noteDimension("mod:also-unmapped"),
                "a dimension resolving to the same folder must not recompile");
        assertEquals("mod:also-unmapped", runtime.activeDimensionName());
        runtime.deactivate();
    }

    @Test
    void dimensionSwitchToABrokenFolderDeactivatesInsteadOfKeepingTheOldDimension(
            @TempDir Path packsRoot) throws IOException {
        writeFolderPack(packsRoot, "broken-nether", Map.of(
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", "this is not glsl at all {{{"));
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.activate("broken-nether"));
        assertEquals("overworld", runtime.activeDimensionName());

        // The nether's folder does not compile: the switch settles as a
        // compile failure with NO pack active - never as the old dimension's
        // pack still in force (R-203). The forge seat's terrain-contract
        // clearing on a failed dimension switch keys on exactly this state.
        assertFalse(runtime.noteDimension("minecraft:the_nether"),
                "a dimension whose folder fails to compile must not report a switch");
        assertFalse(runtime.packActive(),
                "a failed dimension switch leaves no pack active");
        assertNull(runtime.compiledPack());
        assertEquals(PackActivationMachine.State.COMPILE_FAILED,
                runtime.activationMachine().state());
        runtime.deactivate();
    }

    @Test
    void programSetCoversDedicatedProgramsAndCanonicalShadowwater(@TempDir Path packsRoot)
            throws IOException {
        String marker = "// dedicated-program-marker\n";
        Path shaders = writeFolderPack(packsRoot, "covered", Map.ofEntries(
                Map.entry("shadow_solid.vsh", TERRAIN_VSH),
                Map.entry("shadow_solid.fsh", marker + TERRAIN_FSH),
                Map.entry("shadow_cutout.vsh", TERRAIN_VSH),
                Map.entry("shadow_cutout.fsh", marker + TERRAIN_FSH),
                Map.entry("shadowwater.vsh", TERRAIN_VSH),
                Map.entry("shadowwater.fsh", marker + TERRAIN_FSH),
                Map.entry("gbuffers_terrain_solid.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_terrain_solid.fsh", marker + TERRAIN_FSH),
                Map.entry("gbuffers_terrain_cutout_mip.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_terrain_cutout_mip.fsh", marker + TERRAIN_FSH),
                Map.entry("gbuffers_terrain_cutout.vsh", TERRAIN_VSH),
                Map.entry("gbuffers_terrain_cutout.fsh", marker + TERRAIN_FSH)));
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            ProgramSet set = compiled.sourcePack().getProgramSet("overworld");
            assertDedicated(set, ProgramId.ShadowSolid, marker);
            assertDedicated(set, ProgramId.ShadowCutout, marker);
            assertDedicated(set, ProgramId.TerrainSolid, marker);
            assertDedicated(set, ProgramId.TerrainCutoutMip, marker);
            assertDedicated(set, ProgramId.TerrainCutout, marker);
            Optional<ProgramSource> shadowWater = set.getShadowWater();
            assertTrue(shadowWater.isPresent(),
                    "shadowwater.* under its canonical name must load (R-216)");
            assertTrue(shadowWater.get().getFragmentSource().orElseThrow().contains("marker"),
                    "the loaded shadow water program is the canonical-name file");
        }
    }

    private static void assertDedicated(ProgramSet set, ProgramId id, String marker) {
        Optional<ProgramSource> source = set.get(id);
        assertTrue(source.isPresent(),
                id + " must resolve to its dedicated program source, not a fallback (R-216)");
        assertTrue(source.get().getFragmentSource().orElseThrow().contains("marker"),
                id + " must be the dedicated file's source");
    }

    @Test
    void dimensionPropertiesArePreprocessedWithEnvironmentDefines(@TempDir Path packsRoot)
            throws IOException {
        Path shaders = writeFolderPack(packsRoot, "guarded", Map.of(
                "dimension.properties", """
                        #ifdef LO_DIM_MARKER
                        dimension.world9 = minecraft:the_nether
                        #endif
                        """,
                "world9/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world9/gbuffers_terrain.fsh", TERRAIN_FSH,
                "world-1/gbuffers_terrain.vsh", TERRAIN_VSH,
                "world-1/gbuffers_terrain.fsh", TERRAIN_FSH));
        FacetPackCompiler compiler = new FacetPackCompiler();
        PackCompilerCapabilities caps = PackCompilerCapabilities.DEFAULT_VULKAN_13;

        // Without the define, the guarded mapping is preprocessed away and the
        // nether keeps its legacy folder.
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), List.of(), "overworld", caps)) {
            assertEquals("world-1",
                    compiled.sourcePack().folderForDimension("minecraft:the_nether"),
                    "an #ifdef-guarded dimension mapping must not apply without the define");
        }

        // With the define, the mapping applies (C4-14).
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), List.of(new StringPair("LO_DIM_MARKER", "1")),
                "overworld", caps)) {
            assertEquals("world9",
                    compiled.sourcePack().folderForDimension("minecraft:the_nether"),
                    "dimension.properties must be preprocessed with the environment defines");
        }
    }
}
