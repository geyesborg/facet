package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.taumc.glsl.ShaderParser;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BH20-C3: {@code patchCloudMovementTime} used to insert its
 * {@code iris_worldTimeSmooth} uniform immediately after #version, ahead of
 * the hoisted #extension lines. The re-parse in ShaderTransformer ends the
 * header scan at that declaration, so the extensions dropped out of pre()
 * and any shader needing them failed to compile - taking the whole pack
 * activation down with it. The uniform now lands after the full header
 * block (version + extensions), at the first non-header line.
 */
class CloudMovementTimeHeaderContractTest {

    private static final String EXTENSION_FRAGMENT = """
            #version 330 core
            #extension GL_ARB_shader_image_load_store : enable
            uniform float worldTime;
            out vec4 fragColor;
            void main() {
                float cloud_movement = (worldTime + mod(worldDay, 100) * 24000) / 24 * Cloud_Speed;
                fragColor = vec4(cloud_movement);
            }
            """;

    private static final String PLAIN_FRAGMENT = """
            #version 330 core
            uniform float worldTime;
            out vec4 fragColor;
            void main() {
                float cloud_movement = (worldTime + mod(worldDay, 100) * 24000) / 24 * Cloud_Speed;
                fragColor = vec4(cloud_movement);
            }
            """;

    @Test
    void uniformLandsAfterTheExtensionBlockAndTheExtensionSurvivesTheReparse() {
        String patched = CompatibilityTransformer.patchCloudMovementTime(EXTENSION_FRAGMENT);

        // The cloud expression was rewritten onto the supplied uniform...
        assertTrue(patched.contains("iris_worldTimeSmooth + mod(worldDay,100)*24000.0"), patched);
        // ...and the uniform declaration sits below the #extension line.
        int extensionAt = patched.indexOf("#extension GL_ARB_shader_image_load_store");
        int uniformAt = patched.indexOf("uniform float iris_worldTimeSmooth;");
        assertTrue(extensionAt >= 0, patched);
        assertTrue(uniformAt > extensionAt, patched);

        // The re-parse keeps the extension in the header (pre()).
        var parsed = ShaderParser.parseShader(patched);
        String pre = GlslTransformHelpers.getFormattedShader(parsed.pre(), "");
        assertTrue(pre.contains("#extension GL_ARB_shader_image_load_store"), pre);
    }

    @Test
    void uniformStillLandsDirectlyAfterVersionWithoutExtensions() {
        String patched = CompatibilityTransformer.patchCloudMovementTime(PLAIN_FRAGMENT);
        assertTrue(patched.contains("#version 330 core\nuniform float iris_worldTimeSmooth;"), patched);
    }
}
