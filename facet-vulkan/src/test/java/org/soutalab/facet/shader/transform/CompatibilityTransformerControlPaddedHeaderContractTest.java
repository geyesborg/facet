package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL whitespace is ASCII, but {@code headerBlockEnd} trimmed each
 * post-#version line with {@code String.trim}, which also strips every
 * control at or below space. A control-padded #extension, comment or
 * blank line therefore extended the cloud-movement header block as
 * canonical - the {@code iris_worldTimeSmooth} uniform landed below a
 * line that is not a header line - even though an em-space pad already
 * ended the block. Header lines now trim ASCII whitespace only, so a
 * control pad ends the block like any other garbled line. Canonical,
 * ASCII-padded, comment, extension and non-header forms are unchanged.
 */
class CompatibilityTransformerControlPaddedHeaderContractTest {

    private static String fragment(String headerLines) {
        return "#version 330 core\n" + headerLines
                + "uniform float worldTime;\n"
                + "void main() {\n"
                + "    float cloud_movement = (worldTime + mod(worldDay, 100) * 24000) / 24 * Cloud_Speed;\n"
                + "}\n";
    }

    private static int uniformAt(String patched) {
        int at = patched.indexOf("uniform float iris_worldTimeSmooth;");
        assertTrue(at >= 0, patched);
        return at;
    }

    @Test
    void canonicalAndAsciiPaddedExtensionsStillExtendTheHeader() {
        for (String header : new String[] {
                "#extension GL_ARB_shader_image_load_store : enable\n",
                "  #extension GL_ARB_shader_image_load_store : enable \t\n",
                "// note\n#extension GL_ARB_shader_image_load_store : enable\n",
                "\n#extension GL_ARB_shader_image_load_store : enable\n"}) {
            String patched = CompatibilityTransformer.patchCloudMovementTime(fragment(header));
            assertTrue(uniformAt(patched) > patched.indexOf("#extension"), header + " -> " + patched);
        }
    }

    @Test
    void controlPaddedExtensionEndsTheHeaderLikeAnEmSpacePad() {
        for (String pad : new String[] {"\u001c", "\u0001", "\u2003"}) {
            String patched = CompatibilityTransformer.patchCloudMovementTime(
                    fragment(pad + "#extension GL_ARB_shader_image_load_store : enable\n"));
            assertTrue(uniformAt(patched) < patched.indexOf("#extension"), patched);
        }
    }

    @Test
    void controlPaddedCommentAndBlankLinesEndTheHeader() {
        for (String header : new String[] {
                "\u001c// note\n#extension GL_ARB_shader_image_load_store : enable\n",
                "\u2003// note\n#extension GL_ARB_shader_image_load_store : enable\n",
                "\u001c\n#extension GL_ARB_shader_image_load_store : enable\n",
                "\u2003\n#extension GL_ARB_shader_image_load_store : enable\n"}) {
            String patched = CompatibilityTransformer.patchCloudMovementTime(fragment(header));
            assertTrue(uniformAt(patched) < patched.indexOf("#extension"), patched);
        }
    }

    @Test
    void plainFragmentStillLandsDirectlyAfterVersion() {
        String patched = CompatibilityTransformer.patchCloudMovementTime(fragment(""));
        assertTrue(patched.contains("#version 330 core\nuniform float iris_worldTimeSmooth;"), patched);
    }
}
