package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.PackVertexRepack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

/**
 * The T0-3 contract, end to end: a pack compiled by the production compiler
 * (shaderc performance optimisation, which strips every attribute name from the
 * SPIR-V) must still hand the Lane 2 repack an attribute list whose every entry
 * resolves to a real semantic - through the fixed location contract (the
 * locations the transformers inject, completed by the lowering's pack-route
 * contract seats for the attributes packs declare themselves) - and the
 * repacked stream must carry the values the pack reads: the primary UV (the
 * {@code vaUV0} seat), the quad-centroid {@code mc_midTexCoord}, the raw
 * {@code mc_Entity} id at its pinned location 6, and the normalised
 * {@code iris_Entity} id.
 */
class PackAttributeSemanticsContractTest {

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
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord);
            }
            """;

    /**
     * The full non-terrain attribute vocabulary in one vertex stage, in the
     * spelling real packs ship: the pack vocabulary attributes are declared by
     * the pack itself, and {@code at_tangent} is declared BEFORE
     * {@code mc_midTexCoord} so the test fails if either seat is assigned by
     * declaration order instead of by the location contract.
     */
    private static final String ENTITIES_VSH = """
            #version 120
            uniform int entityId;
            attribute vec4 at_tangent;
            attribute vec4 mc_midTexCoord;
            attribute vec4 mc_Entity;
            varying vec2 texcoord;
            varying vec2 lightcoord;
            varying vec4 tint;
            varying vec3 norm;
            varying vec2 midcoord;
            varying float entityMark;
            varying float tangentMark;
            varying float mcEntityMark;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                lightcoord = gl_MultiTexCoord1.xy;
                tint = gl_Color;
                norm = gl_Normal;
                midcoord = mc_midTexCoord.xy;
                entityMark = float(entityId);
                tangentMark = at_tangent.x;
                mcEntityMark = mc_Entity.x;
                gl_Position = ftransform();
            }
            """;

    private static final String ENTITIES_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec2 lightcoord;
            varying vec4 tint;
            varying vec3 norm;
            varying vec2 midcoord;
            varying float entityMark;
            varying float tangentMark;
            varying float mcEntityMark;
            void main() {
                vec4 c = texture2D(gtexture, texcoord) * tint;
                c.rgb += (norm + vec3(lightcoord, 0.0) + vec3(midcoord, 0.0)) * 0.001
                        + entityMark * 0.00001 + tangentMark * 0.000001
                        + mcEntityMark * 0.00000001;
                gl_FragData[0] = c;
            }
            """;

    private static final String SKYBASIC_VSH = """
            #version 120
            varying vec4 tint;
            varying vec2 texcoord;
            void main() {
                tint = gl_Color;
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String SKYBASIC_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec4 tint;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    /**
     * The constants a real entity capture carries: the ITEM layout has no lightmap
     * field, so the light map arrives as the draw's per-draw constant (the texture
     * unit constant the game set), exactly as the capture ledger records it.
     */
    private static final PackVertexRepack.DrawConstants CAPTURE_CONSTANTS =
            new PackVertexRepack.DrawConstants(null, null, new float[]{0.5f, 0.25f});

    /** One ITEM quad (format 4): pos3f, col4ub, tex2f, nrm3b + pad = 28 bytes. */
    private static byte[] itemQuad() {
        ByteBuffer buffer = ByteBuffer.allocate(28 * 4).order(ByteOrder.LITTLE_ENDIAN);
        float[][] pos = {{0f, 0f, 0f}, {1f, 0f, 0f}, {1f, 1f, 0f}, {0f, 1f, 0f}};
        float[][] uv = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};
        for (int i = 0; i < 4; i++) {
            buffer.putFloat(pos[i][0]).putFloat(pos[i][1]).putFloat(pos[i][2]);
            buffer.put((byte) 255).put((byte) 128).put((byte) 0).put((byte) 255);
            buffer.putFloat(uv[i][0]).putFloat(uv[i][1]);
            buffer.put((byte) 0).put((byte) 0).put((byte) 127).put((byte) 0);
        }
        return buffer.array();
    }

    /** The byte offset of {@code location}'s attribute inside one repacked vertex. */
    private static int offsetOf(List<PackVertexRepack.Attribute> attributes, int location) {
        int offset = 0;
        for (PackVertexRepack.Attribute attribute : attributes) {
            if (attribute.location() == location) {
                return offset;
            }
            offset += Math.max(1, Math.min(attribute.components(), 4)) * 4;
        }
        return -1;
    }

    @Test
    void compiledPackAttributesAllResolveAndRepackCarriesTheValues(@TempDir Path tempDir)
            throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), """
                flip.prepare.colortex0 = false
                flip.prepare.colortex1 = true
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("block.properties"), """
                block.10008 = minecraft:water
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), TERRAIN_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), TERRAIN_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.vsh"), ENTITIES_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_entities.fsh"), ENTITIES_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_skybasic.vsh"), SKYBASIC_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_skybasic.fsh"), SKYBASIC_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("prepare.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("prepare.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        CompiledShaderPack pack;
        try {
            pack = compiler.compile(
                    shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13);
        } catch (Throwable failure) {
            // The CI console prints only the exception class and top frame; flatten
            // the whole cause chain into the assertion message so a compile failure
            // is diagnosable from the log alone.
            StringBuilder chain = new StringBuilder("compile threw:");
            for (Throwable t = failure; t != null; t = t.getCause()) {
                chain.append(" [").append(t.getClass().getSimpleName()).append(": ")
                        .append(String.valueOf(t.getMessage()).replace('\n', ' '))
                        .append("]");
            }
            StackTraceElement[] trace = failure.getStackTrace();
            for (int i = 0; i < Math.min(6, trace.length); i++) {
                chain.append(" at ").append(trace[i]);
            }
            throw new AssertionError(chain.toString());
        }
        try (CompiledShaderPack compiled = pack) {
            for (String program : List.of("gbuffers_entities", "gbuffers_skybasic")) {
                var spec = compiled.nonTerrainPrograms().program(program);
                assertTrue(spec.isPresent(), "catalog holds " + program);
                // The production construction: reflect the compiled vertex stage and
                // build the repack attribute list exactly as the executor does.
                var attributes = PackFrameExecutor.attributesOf(
                        SpirvReflection.reflect(spec.get().spirv().vertexWords()).inputs());
                assertNotNull(attributes);
                assertTrue(attributes.size() >= 3,
                        program + " reflects a real attribute list: " + attributes);
                var result = PackVertexRepack.repackExpanded(itemQuad(), 4, 4,
                        PackVertexRepack.GL_QUADS, attributes, 100, CAPTURE_CONSTANTS);
                assertNotNull(result, program + " repacks");
                assertEquals(0, result.unknownAttributes(),
                        program + " attributes all resolve: " + attributes);
                assertEquals(attributes.size(),
                        Long.bitCount(result.filledMask()),
                        program + " attributes all filled: " + attributes);
            }

            var entities = compiled.nonTerrainPrograms().program("gbuffers_entities")
                    .orElseThrow();
            var attributes = PackFrameExecutor.attributesOf(
                    SpirvReflection.reflect(entities.spirv().vertexWords()).inputs());
            var result = PackVertexRepack.repackExpanded(itemQuad(), 4, 4,
                    PackVertexRepack.GL_QUADS, attributes, 100, CAPTURE_CONSTANTS);
            assertNotNull(result);
            ByteBuffer out = ByteBuffer.wrap(result.vertices())
                    .order(ByteOrder.LITTLE_ENDIAN);
            int stride = result.strideBytes();
            // vaUV0 (location 2): the captured UVs, w = 1.
            int uv = offsetOf(attributes, 2);
            assertTrue(uv >= 0, "entities declares the primary UV seat: " + attributes);
            assertEquals(1.0f, out.getFloat(stride + uv), 0.0f);
            assertEquals(0.0f, out.getFloat(stride + uv + 4), 0.0f);
            assertEquals(1.0f, out.getFloat(uv + 12), 0.0f);
            // mc_midTexCoord (location 5): the quad centroid (0.5, 0.5).
            int mid = offsetOf(attributes, 5);
            assertTrue(mid >= 0, "entities declares the mid-texcoord seat: " + attributes);
            assertEquals(0.5f, out.getFloat(mid), 0.0f);
            assertEquals(0.5f, out.getFloat(mid + 4), 0.0f);
            // at_tangent (location 13): declared before mc_midTexCoord in the
            // source, so this seat only holds if the contract, not declaration
            // order, assigned the locations.
            int tangent = offsetOf(attributes, 13);
            assertTrue(tangent >= 0, "entities declares the tangent seat: " + attributes);
            // The tangent's actual values (Neon at_tangent ruling, Wave 3): the
            // ITEM quad lies in the XY plane with +Z normals and axis-aligned
            // UVs, so T = +X and dot(T, N) = 0; the handedness is -1 because
            // (T x N) . B = -1 for this winding - the pre-fix code wrote +1
            // here (the inverted-sign defect) on both of the quad's triangles.
            for (int vertex : new int[]{0, 5}) {
                int at = vertex * stride + tangent;
                assertEquals(1.0f, out.getFloat(at), 1e-6f,
                        "vertex " + vertex + " tangent x");
                assertEquals(0.0f, out.getFloat(at + 4), 1e-6f,
                        "vertex " + vertex + " tangent y");
                assertEquals(0.0f, out.getFloat(at + 8), 1e-6f,
                        "vertex " + vertex + " tangent z (== dot(T, N) for N = +Z)");
                assertEquals(-1.0f, out.getFloat(at + 12), 0.0f,
                        "vertex " + vertex + " tangent handedness");
            }
            // iris_Entity (location 10): the draw's id, normalised for the
            // round(x * 65535) decode the vertex stage performs.
            int entity = offsetOf(attributes, 10);
            assertTrue(entity >= 0, "entities declares the entity seat: " + attributes);
            assertEquals(100 / 65535.0f, out.getFloat(entity), 1.0e-9f);
            // mc_Entity (location 6): the attribute the pack declares itself,
            // pinned by the lowering's contract seat and resolved by the
            // repack's location fallback - the raw per-draw id, not the
            // normalised info vector. Before the fallback carried case 6 this
            // attribute arrived as zeros and counted as unknown.
            int mcEntity = offsetOf(attributes, 6);
            assertTrue(mcEntity >= 0, "entities declares the mc_Entity seat: " + attributes);
            assertEquals(100.0f, out.getFloat(mcEntity), 0.0f);
        }
    }
}
