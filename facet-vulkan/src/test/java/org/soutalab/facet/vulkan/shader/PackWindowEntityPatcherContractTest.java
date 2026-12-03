/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackDrawData;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;
import org.soutalab.facet.vulkan.pack.SpirvReflection;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The ownership contract between the entity patcher and the per-draw draw
 * record (Run 4-2 seat 1, Neon ruling 2026-12-03): {@code currentRenderedItemId}
 * belongs to the {@code PackDrawData} SSBO alone. The entity patcher used to
 * claim it too, localizing the pack's uniform into a plain global assigned
 * from {@code iris_entityInfo.z} - a seat the vertex repack writes as the
 * none value unconditionally (the repack carries no rendered-item id), so
 * the localized read was {@code -1} forever while the real per-draw value
 * sat in the record; and once the window header's define for the field
 * expanded inside that global's own declaration, the program stopped
 * compiling at all. The patcher must leave the name a uniform, so the
 * window lowering partitions it out of the frame block and redirects it
 * at the draw record like every other draw field.
 */
class PackWindowEntityPatcherContractTest {

    /** Complementary's gbuffers_entities shape: both stages declare the
     * two ids, the fragment reads both, the vertex reads neither. */
    private static final String ENTITIES_VSH = """
            #version 120
            uniform int entityId;
            uniform int currentRenderedItemId;
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String ENTITIES_FSH = """
            #version 120
            uniform sampler2D gtexture;
            uniform int entityId;
            uniform int currentRenderedItemId;
            varying vec2 texcoord;
            void main() {
                float m = (entityId == 10100 || currentRenderedItemId == 0) ? 0.0 : 1.0;
                gl_FragData[0] = texture2D(gtexture, texcoord) * m;
            }
            """;

    /** A plain (non-uniform) top-level declaration of {@code name}: the
     * localization's injected shape. The surviving uniform spelling
     * contains the same tail, so the check anchors on the declaration not
     * being the uniform one. */
    private static boolean declaresPlainGlobal(String source, String name) {
        return java.util.regex.Pattern
                .compile("(?<!uniform )\\bint " + java.util.regex.Pattern.quote(name) + ";")
                .matcher(source).find();
    }

    @Test
    void theItemIdSurvivesThePatchAsAUniform() {
        ModPushConstantLimit.noteDevice(128);
        try {
            Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                    ENTITIES_VSH, null, ENTITIES_FSH, InputAvailability.ALL);
            String vsh = transformed.get(PatchShaderType.VERTEX);
            String fsh = transformed.get(PatchShaderType.FRAGMENT);

            // entityId is still localized from the vertex attribute...
            assertTrue(fsh.contains("int entityId;"),
                    "entityId must stay attribute-fed:\\n" + fsh);
            // ...but the item id is not localized in either stage: no plain
            // global, and nothing reads the repack's none seat for it.
            for (String stage : new String[]{vsh, fsh}) {
                assertFalse(declaresPlainGlobal(stage, "currentRenderedItemId"),
                        "the item id was localized into a plain global:\\n" + stage);
                assertFalse(stage.contains("currentRenderedItemId = iris_entityInfo"),
                        "the item id was assigned from the entity attribute:\\n" + stage);
                assertFalse(stage.contains("iris_entityInfo.z"),
                        "the item id was routed at the repack's none seat:\\n" + stage);
            }
            assertTrue(fsh.contains("uniform int currentRenderedItemId;"),
                    "the item id must survive the patch as a uniform:\\n" + fsh);
        } finally {
            ModPushConstantLimit.forgetDeviceForTest();
        }
    }

    /**
     * The supply half of the same contract, end to end through the pack
     * compiler: a mini pack whose entities program reads both ids compiles
     * (under the pre-rework localization this pack failed or routed the
     * item read at the dead attribute seat), and the compiled fragment
     * module carries the facetDrawData storage buffer at its production
     * binding — the record the item id's uniform read is lowered onto.
     */
    @Test
    void thePackCompilerRoutesTheItemIdAtTheDrawRecord(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir)
            throws java.io.IOException {
        java.nio.file.Path shaders = tempDir.resolve("shaders");
        java.nio.file.Files.createDirectories(shaders);
        java.nio.charset.Charset utf8 = java.nio.charset.StandardCharsets.UTF_8;
        java.nio.file.Files.writeString(shaders.resolve("shaders.properties"), """
                uniform.float.myDayFactor = clamp(sunAngle * 2.0, 0.0, 1.0)
                flip.prepare.colortex0 = false
                flip.prepare.colortex1 = true
                flip.composite1.colortex0 = true
                """, utf8);
        java.nio.file.Files.writeString(shaders.resolve("block.properties"), """
                block.10008 = minecraft:water
                block.10018 = minecraft:leaves
                """, utf8);
        java.nio.file.Files.writeString(shaders.resolve("common.glsl"), """
                vec4 boostColor(vec4 c) {
                    return c * vec4(1.0);
                }
                """, utf8);
        String terrainVsh = """
                #version 120
                attribute vec2 mc_Entity;
                varying vec2 texcoord;
                varying vec4 tint;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    tint = gl_Color;
                    float entityFlag = mc_Entity.x;
                    gl_Position = ftransform() + vec4(entityFlag * 0.0, 0.0, 0.0, 0.0);
                }
                """;
        String terrainFsh = """
                #version 120
                #include "/common.glsl"
                uniform sampler2D gtexture;
                uniform float myDayFactor;
                varying vec2 texcoord;
                varying vec4 tint;
                void main() {
                    gl_FragData[0] = boostColor(texture2D(gtexture, texcoord) * tint) * myDayFactor;
                }
                """;
        String postVsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """;
        String postFsh = """
                #version 120
                uniform sampler2D colortex0;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(colortex0, texcoord);
                }
                """;
        java.nio.file.Files.writeString(shaders.resolve("shadow.vsh"), terrainVsh, utf8);
        java.nio.file.Files.writeString(shaders.resolve("shadow.fsh"), terrainFsh, utf8);
        java.nio.file.Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), terrainVsh, utf8);
        java.nio.file.Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), terrainFsh, utf8);
        java.nio.file.Files.writeString(shaders.resolve("gbuffers_water.vsh"), terrainVsh, utf8);
        java.nio.file.Files.writeString(shaders.resolve("gbuffers_water.fsh"), terrainFsh, utf8);
        java.nio.file.Files.writeString(shaders.resolve("gbuffers_entities.vsh"), """
                #version 120
                attribute vec4 mc_Entity;
                uniform int entityId;
                uniform int currentRenderedItemId;
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform()
                            + vec4(float(entityId + currentRenderedItemId) * 0.0);
                }
                """, utf8);
        java.nio.file.Files.writeString(shaders.resolve("gbuffers_entities.fsh"), """
                #version 120
                uniform sampler2D gtexture;
                uniform int entityId;
                uniform int currentRenderedItemId;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(gtexture, texcoord)
                            + vec4(float(entityId + currentRenderedItemId) * 0.0);
                }
                """, utf8);
        for (String post : new String[]{"prepare", "deferred", "composite", "composite1", "final"}) {
            java.nio.file.Files.writeString(shaders.resolve(post + ".vsh"), postVsh, utf8);
            java.nio.file.Files.writeString(shaders.resolve(post + ".fsh"), postFsh, utf8);
        }

        org.soutalab.facet.shader.compiler.FacetPackCompiler compiler =
                new org.soutalab.facet.shader.compiler.FacetPackCompiler();
        try (org.soutalab.facet.shader.compiler.CompiledShaderPack compiled = compiler.compile(
                shaders, java.util.Map.of(),
                org.soutalab.facet.shader.features.PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            var spec = compiled.nonTerrainPrograms().program("gbuffers_entities");
            assertTrue(spec.isPresent(), "the entities program did not compile");
            System.out.println("DEBUG-VSH-DESC " + SpirvReflection
                    .reflect(spec.get().spirv().vertexWords()).descriptors());
            System.out.println("DEBUG-FSH-DESC " + SpirvReflection
                    .reflect(spec.get().spirv().fragmentWords()).descriptors());
            boolean drawRecordBound = SpirvReflection
                    .reflect(spec.get().spirv().fragmentWords()).descriptors().stream()
                    .anyMatch(d -> d.set() == 0 && d.binding() == PackDrawData.BINDING
                            && d.kind() == SpirvReflection.DescriptorKind.STORAGE_BUFFER);
            assertTrue(drawRecordBound,
                    "the draw record array is not bound in the entities fragment module");
        }
    }

    /** All eight draw fields declared as uniforms and read: the attribute
     * patch must not turn any of them into a plain global fed from the
     * entity attribute - the patcher's names and the record's fields are
     * disjoint sets. */
    private static final String ALL_FIELDS_VSH = """
            #version 120
            uniform mat4 iris_ModelViewMatrix;
            uniform mat4 iris_ModelViewMatrixInverse;
            uniform mat3 iris_NormalMatrix;
            uniform mat4 iris_ProjectionMatrix;
            uniform mat4 iris_ProjectionMatrixInverse;
            uniform vec4 iris_ColorModulator;
            uniform int renderStage;
            uniform int currentRenderedItemId;
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = iris_ProjectionMatrix * iris_ModelViewMatrix
                        * vec4(gl_Vertex.xyz, 1.0);
            }
            """;

    private static final String ALL_FIELDS_FSH = """
            #version 120
            uniform mat4 iris_ModelViewMatrix;
            uniform mat4 iris_ModelViewMatrixInverse;
            uniform mat3 iris_NormalMatrix;
            uniform mat4 iris_ProjectionMatrix;
            uniform mat4 iris_ProjectionMatrixInverse;
            uniform vec4 iris_ColorModulator;
            uniform int renderStage;
            uniform int currentRenderedItemId;
            varying vec2 texcoord;
            void main() {
                vec3 p = (iris_ModelViewMatrixInverse * vec4(0.0)).xyz
                        + (iris_ProjectionMatrixInverse * vec4(0.0)).xyz;
                vec3 n = iris_NormalMatrix * vec3(p.x);
                float s = float(renderStage + currentRenderedItemId);
                gl_FragData[0] = iris_ColorModulator + vec4(n, s * 0.0);
            }
            """;

    @Test
    void noDrawRecordFieldIsLocalizedByTheAttributePatch() {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                ALL_FIELDS_VSH, null, ALL_FIELDS_FSH, InputAvailability.ALL);
        String vsh = transformed.get(PatchShaderType.VERTEX);
        String fsh = transformed.get(PatchShaderType.FRAGMENT);
        for (PackDrawData.Field field : PackDrawData.FIELDS) {
            for (String stage : new String[]{vsh, fsh}) {
                assertFalse(stage.contains(field.planName() + " = iris_entityInfo"),
                        "draw field " + field.planName()
                                + " was localized onto the entity attribute:\\n" + stage);
            }
        }
        // The two int fields keep their uniform spelling outright (the
        // localization's bare-global shape is what the seat-1 failure was
        // made of, so pin its absence, not just the assignment's).
        for (String stage : new String[]{vsh, fsh}) {
            assertFalse(declaresPlainGlobal(stage, "renderStage"),
                    "renderStage was localized into a plain global:\\n" + stage);
            assertFalse(declaresPlainGlobal(stage, "currentRenderedItemId"),
                    "currentRenderedItemId was localized into a plain global:\\n" + stage);
        }
        assertTrue(fsh.contains("uniform int renderStage;"),
                "renderStage must survive as a uniform:\\n" + fsh);
        assertTrue(fsh.contains("uniform int currentRenderedItemId;"),
                "currentRenderedItemId must survive as a uniform:\\n" + fsh);
    }
}
