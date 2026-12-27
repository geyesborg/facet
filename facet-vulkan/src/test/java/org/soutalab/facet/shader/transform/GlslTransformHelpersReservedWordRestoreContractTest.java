package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.taumc.glsl.ShaderParser;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Restoring reserved words must follow the emitted GLSL version: {@code sample},
 * {@code subroutine} and {@code patch} are legal identifiers below 400 and keywords
 * from 400 on, while {@code common} and its sibling reserved words stay reserved.
 * Restoring unconditionally put a bare keyword under a version-hoisted shader
 * (e.g. 330 with imageLoad emitted as 420) and broke its compile.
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
    void onlyTheFrom400WordsAreRestoredBelow400() {
        String source = """
                #version 330 core
                float sample, subroutine, patch, common, partition, active, filter, resource;
                """;
        String at330 = renameParseRestore(source, 330);
        for (String word : List.of("sample", "subroutine", "patch")) {
            assertEquals(1, count(at330, word), at330);
            assertEquals(0, count(at330, "facet_resv_" + word), at330);
        }
        for (String word : List.of("common", "partition", "active", "filter", "resource")) {
            assertEquals(0, count(at330, word), at330);
            assertEquals(1, count(at330, "facet_resv_" + word), at330);
        }

        String at400 = renameParseRestore(source.replace("#version 330", "#version 400"), 400);
        for (String word : ALL_RESERVED) {
            assertEquals(0, count(at400, word), at400);
            assertEquals(1, count(at400, "facet_resv_" + word), at400);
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
