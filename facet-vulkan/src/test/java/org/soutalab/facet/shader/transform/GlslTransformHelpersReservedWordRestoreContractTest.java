package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;
import org.taumc.glsl.ShaderParser;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Restoring reserved words must follow each word's own minimum GLSL version:
 * {@code sample}, {@code subroutine} and {@code patch} are legal identifiers below 400
 * and keywords from 400 on, {@code resource} is legal through 410 and reserved from 420,
 * and {@code common}/{@code partition}/{@code active}/{@code filter} stay reserved across
 * the emitted range. Linked stages restore against one program-wide version so a shared
 * varying/uniform keeps the same spelling in every stage. Restoring unconditionally put
 * a bare keyword under a version-hoisted shader (e.g. 330 with imageLoad emitted as 420)
 * and broke its compile.
 */
class GlslTransformHelpersReservedWordRestoreContractTest {

    private static final String VERTEX = """
            #version 330 core
            void main() { gl_Position = vec4(0.0); }
            """;

    private static final List<String> ALL_RESERVED = List.of(
            "sample", "subroutine", "common", "partition", "active", "filter", "resource", "patch"
    );

    @BeforeEach
    @AfterEach
    void restoreDefaultCaps() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
    }

    private static String renameParseRestore(String source, int targetVersion) {
        String renamed = GlslTransformHelpers.renameReservedWords(source, targetVersion);
        var parsed = ShaderParser.parseShader(renamed);
        GlslTransformHelpers.restoreReservedWordsInTree(parsed.full(), targetVersion);
        return GlslTransformHelpers.getFormattedShader(parsed.full(), "");
    }

    private static int count(String source, String word) {
        Matcher matcher = Pattern.compile("\\b" + Pattern.quote(word) + "\\b").matcher(source);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static String patchCompositeFragment(String fragment) {
        var result = TransformPatcher.patchComposite(VERTEX, null, fragment);
        assertNotNull(result);
        String output = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(output);
        return output;
    }

    @Test
    void restoresWordsLegalAt330AcrossDeclarationsAndReferences() {
        String restored = renameParseRestore("""
                #version 330 core
                struct Light {
                    float sample;
                };
                float subroutine(float sample) {
                    return sample + 1.0;
                }
                float patch(float value) {
                    return value;
                }
                void main() {
                    Light light;
                    light.sample = subroutine(patch(1.0));
                }
                """, 330);
        assertEquals(4, count(restored, "sample"), restored);
        assertEquals(2, count(restored, "subroutine"), restored);
        assertEquals(2, count(restored, "patch"), restored);
        assertTrue(restored.contains("light.sample"), restored);
        assertFalse(restored.contains("facet_resv_"), restored);
    }

    @Test
    void keepsEveryWordPrefixedAt430() {
        String restored = renameParseRestore("""
                #version 430 core
                struct Light {
                    float sample;
                };
                float patch(float subroutine) {
                    return subroutine;
                }
                void main() {
                    Light common;
                    common.sample = patch(1.0);
                    float active = common.sample;
                    float filter = active;
                    float resource = filter;
                    float partition = resource;
                }
                """, 430);
        for (String word : ALL_RESERVED) {
            assertEquals(0, count(restored, word), word + " in:\n" + restored);
            assertTrue(restored.contains("facet_resv_" + word), word + " in:\n" + restored);
        }
        assertEquals(3, count(restored, "facet_resv_sample"), restored);
        assertEquals(3, count(restored, "facet_resv_common"), restored);
    }

    @Test
    void restoresEachWordOnlyBelowItsOwnMinimumVersion() {
        String template = """
                #version %d core
                float sample, subroutine, patch, common, partition, active, filter, resource;
                """;
        // sample/subroutine/patch are legal at 330, resource is legal at 330/400/410.
        String at330 = renameParseRestore(template.formatted(330), 330);
        for (String word : List.of("sample", "subroutine", "patch", "resource")) {
            assertEquals(1, count(at330, word), word + " in:\n" + at330);
            assertEquals(0, count(at330, "facet_resv_" + word), word + " in:\n" + at330);
        }
        for (String word : List.of("common", "partition", "active", "filter")) {
            assertEquals(0, count(at330, word), word + " in:\n" + at330);
            assertEquals(1, count(at330, "facet_resv_" + word), word + " in:\n" + at330);
        }

        // At 400/410 the 400 keywords stay prefixed while resource is still restored.
        for (int version : List.of(400, 410)) {
            String restored = renameParseRestore(template.formatted(version), version);
            assertEquals(1, count(restored, "resource"), restored);
            assertEquals(0, count(restored, "facet_resv_resource"), restored);
            for (String word : List.of("sample", "subroutine", "patch", "common", "partition", "active", "filter")) {
                assertEquals(0, count(restored, word), word + " in:\n" + restored);
                assertEquals(1, count(restored, "facet_resv_" + word), word + " in:\n" + restored);
            }
        }

        // Resource becomes a keyword at 420; every word stays prefixed from there on.
        String at420 = renameParseRestore(template.formatted(420), 420);
        for (String word : ALL_RESERVED) {
            assertEquals(0, count(at420, word), word + " in:\n" + at420);
            assertEquals(1, count(at420, "facet_resv_" + word), word + " in:\n" + at420);
        }
    }

    @Test
    void shaderTransformerRestoresSampleWhenEmittedVersionStays330() {
        String output = patchCompositeFragment("""
                #version 330 core
                uniform sampler2D tex;
                out vec4 fragColor;
                void main() {
                    float sample = texture(tex, vec2(0.0)).r;
                    float common = sample;
                    fragColor = vec4(common);
                }
                """);
        assertTrue(output.contains("#version 330"), output);
        assertEquals(2, count(output, "sample"), output);
        assertEquals(0, count(output, "facet_resv_sample"), output);
        assertEquals(0, count(output, "common"), output);
        assertEquals(2, count(output, "facet_resv_common"), output);
    }

    @Test
    void versionUpgradeForImageLoadKeepsSamplePrefixed() {
        String output = patchCompositeFragment("""
                #version 330 core
                layout(rgba8) uniform image2D img;
                out vec4 fragColor;
                void main() {
                    vec4 sample = imageLoad(img, ivec2(0, 0));
                    fragColor = sample;
                }
                """);
        assertTrue(output.contains("#version 420"), output);
        assertEquals(0, count(output, "sample"), output);
        assertEquals(2, count(output, "facet_resv_sample"), output);
    }

    @Test
    void linkedStagesBelow400RestoreSharedInterfaceNameInBothStages() {
        String vertex = """
                #version 330 core
                out float sample;
                void main() {
                    sample = 1.0;
                    gl_Position = vec4(0.0);
                }
                """;
        String fragment = """
                #version 330 core
                in float sample;
                out vec4 fragColor;
                void main() {
                    fragColor = vec4(sample);
                }
                """;
        Map<PatchShaderType, String> result = TransformPatcher.patchComposite(vertex, null, fragment);
        assertNotNull(result);
        String vsh = result.get(PatchShaderType.VERTEX);
        String fsh = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(vsh);
        assertNotNull(fsh);
        assertTrue(vsh.contains("#version 330"), vsh);
        assertTrue(fsh.contains("#version 330"), fsh);
        // Both stages restore the shared name, so the varying links.
        for (String stage : List.of(vsh, fsh)) {
            assertEquals(0, count(stage, "facet_resv_sample"), stage);
            assertTrue(count(stage, "sample") >= 2, stage);
        }
    }

    @Test
    void linkedStagesKeepSharedInterfaceNamePrefixedWhenOneStageHoistsTo420() {
        String vertex = """
                #version 330 core
                out float sample;
                void main() {
                    sample = 1.0;
                    gl_Position = vec4(0.0);
                }
                """;
        String fragment = """
                #version 330 core
                layout(rgba8) uniform image2D img;
                in float sample;
                out vec4 fragColor;
                void main() {
                    fragColor = vec4(sample) + imageLoad(img, ivec2(0, 0));
                }
                """;
        Map<PatchShaderType, String> result = TransformPatcher.patchComposite(vertex, null, fragment);
        assertNotNull(result);
        String vsh = result.get(PatchShaderType.VERTEX);
        String fsh = result.get(PatchShaderType.FRAGMENT);
        assertNotNull(vsh);
        assertNotNull(fsh);
        assertTrue(vsh.contains("#version 330"), vsh);
        assertTrue(fsh.contains("#version 420"), fsh);
        // The 420 fragment stage must keep the prefix, and the 330 vertex stage
        // must match it rather than restoring a bare keyword the fragment cannot see.
        for (String stage : List.of(vsh, fsh)) {
            assertEquals(0, count(stage, "sample"), stage);
            assertTrue(count(stage, "facet_resv_sample") >= 2, stage);
        }
    }

    @Test
    void hoistedLinkedProgramReportsReservedUniformAsGlNameThroughLowering() {
        String vertex = """
                #version 330 core
                uniform float resource;
                void main() {
                    gl_Position = vec4(resource, 0.0, 0.0, 1.0);
                }
                """;
        String fragment = """
                #version 330 core
                layout(rgba8) uniform image2D img;
                uniform float resource;
                out vec4 fragColor;
                void main() {
                    fragColor = vec4(resource) + imageLoad(img, ivec2(0, 0));
                }
                """;
        Map<PatchShaderType, String> patched = TransformPatcher.patchComposite(vertex, null, fragment);
        assertNotNull(patched);
        String vsh = patched.get(PatchShaderType.VERTEX);
        String fsh = patched.get(PatchShaderType.FRAGMENT);
        assertNotNull(vsh);
        assertNotNull(fsh);
        assertTrue(fsh.contains("#version 420"), fsh);
        assertTrue(vsh.contains("facet_resv_resource"), vsh);
        assertTrue(fsh.contains("facet_resv_resource"), fsh);

        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vsh, fsh);
        assertTrue(lowered.ok(), () -> "lowering refused: " + lowered.failure());
        assertEquals(1L, lowered.uniforms().stream()
                        .filter(member -> member.name().equals("resource")).count(),
                lowered.uniforms().toString());
        assertTrue(lowered.uniforms().stream()
                        .noneMatch(member -> member.name().contains("facet_resv_")),
                lowered.uniforms().toString());
        assertTrue(lowered.vertex().contains("facet_r_resource"), lowered.vertex());
        assertFalse(lowered.vertex().contains("facet_resv_"), lowered.vertex());
        assertFalse(lowered.fragment().contains("facet_resv_"), lowered.fragment());
    }

    @Test
    void hoistedLinkedProgramReportsReservedSamplerAndImageAsGlNames() {
        String vertex = """
                #version 330 core
                uniform sampler2D resource;
                out vec2 uv;
                void main() {
                    uv = vec2(0.0);
                    gl_Position = vec4(texture(resource, uv).r);
                }
                """;
        String fragment = """
                #version 330 core
                uniform sampler2D resource;
                in vec2 uv;
                layout(rgba8) uniform image2D destination;
                out vec4 fragColor;
                void main() {
                    fragColor = vec4(texture(resource, uv).r) + imageLoad(destination, ivec2(0, 0));
                }
                """;
        Map<PatchShaderType, String> patched = TransformPatcher.patchComposite(vertex, null, fragment);
        assertNotNull(patched);
        String vsh = patched.get(PatchShaderType.VERTEX);
        String fsh = patched.get(PatchShaderType.FRAGMENT);
        assertNotNull(vsh);
        assertNotNull(fsh);
        assertTrue(fsh.contains("#version 420"), fsh);
        assertTrue(fsh.contains("facet_resv_resource"), fsh);

        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vsh, fsh);
        assertTrue(lowered.ok(), () -> "lowering refused: " + lowered.failure());
        assertEquals(List.of("resource"), lowered.samplers().stream()
                .map(ModGlslTranslator.SamplerBinding::name).toList());
        assertEquals(List.of("destination"), lowered.images().stream()
                .map(ModGlslTranslator.ImageBinding::name).toList());
        assertFalse(lowered.vertex().contains("facet_resv_"), lowered.vertex());
        assertFalse(lowered.fragment().contains("facet_resv_"), lowered.fragment());
    }

    @Test
    void hoistedProgramReportsReservedImageNameAsGlName() {
        String fragment = """
                #version 330 core
                layout(rgba8) uniform image2D resource;
                out vec4 fragColor;
                void main() {
                    fragColor = imageLoad(resource, ivec2(0, 0));
                }
                """;
        Map<PatchShaderType, String> patched = TransformPatcher.patchComposite(VERTEX, null, fragment);
        assertNotNull(patched);
        String fsh = patched.get(PatchShaderType.FRAGMENT);
        assertNotNull(fsh);
        assertTrue(fsh.contains("#version 420"), fsh);
        assertTrue(fsh.contains("facet_resv_resource"), fsh);

        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(VERTEX, fsh);
        assertTrue(lowered.ok(), () -> "lowering refused: " + lowered.failure());
        assertEquals(List.of("resource"), lowered.images().stream()
                .map(ModGlslTranslator.ImageBinding::name).toList());
    }

    @Test
    void versionUpgradeForStd430KeepsSamplePrefixed() {
        String output = patchCompositeFragment("""
                #version 330 core
                layout(std430, binding = 0) readonly buffer Data { float values[]; };
                out vec4 fragColor;
                void main() {
                    float sample = values[0];
                    fragColor = vec4(sample);
                }
                """);
        assertTrue(output.contains("#version 430"), output);
        assertEquals(0, count(output, "sample"), output);
        assertEquals(2, count(output, "facet_resv_sample"), output);
    }
}
