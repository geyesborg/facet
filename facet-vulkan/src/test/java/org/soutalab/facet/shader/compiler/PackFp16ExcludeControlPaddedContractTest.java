package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A control-padded name in the {@code facet.pack.fp16Exclude} probe must not
 * exclude a program from FP16 lowering: probe whitespace is ASCII, so a pad
 * such as U+001C stays attached to the name and misses, exactly like an
 * em-space pad. Canonical and ASCII-padded names still exclude.
 */
class PackFp16ExcludeControlPaddedContractTest {

    private static final String VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                vec4 c = texture2D(gtexture, texcoord);
                c = c * vec4(0.9, 0.8, 0.7, 1.0) + vec4(0.01, 0.02, 0.03, 0.0);
                gl_FragData[0] = c;
            }
            """;

    private static boolean hasFloat16Type(int[] words) {
        for (int i = 5; i < words.length; ) {
            int wc = words[i] >>> 16;
            int op = words[i] & 0xFFFF;
            if (wc == 0) break;
            if (op == 22 && wc >= 3 && words[i + 2] == 16) return true; // OpTypeFloat 16
            i += wc;
        }
        return false;
    }

    private static boolean lowered(String probeValue, String programName) {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13
                .withShaderFloat16(true, 0x1002)); // RADV-like: FP16 on, no Intel size gate
        if (probeValue == null) {
            System.clearProperty("facet.debug.probes");
        } else {
            System.setProperty("facet.debug.probes", "facet.pack.fp16Exclude=" + probeValue);
        }
        try {
            PackSpirvCompiler.CompiledProgram program = PackSpirvCompiler.SHADERC.compileGraphics(
                    programName, VSH, FSH, null);
            assertNotNull(program);
            return hasFloat16Type(program.spirv().fragmentWords());
        } finally {
            System.clearProperty("facet.debug.probes");
            PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
        }
    }

    @Test
    void controlPaddedProbeNameDoesNotExclude() {
        assertTrue(lowered("\u001cgbuffers_textured", "gbuffers_textured"),
                "a control-padded probe name must miss and the program stay FP16-lowered");
        assertTrue(lowered("gbuffers_textured\u001d+composite", "gbuffers_textured"),
                "a trailing control pad must miss like an em-space pad");
        assertTrue(lowered("\u2003gbuffers_textured", "gbuffers_textured"),
                "an em-space-padded probe name already misses and must keep missing");
    }

    @Test
    void canonicalAndAsciiPaddedProbeNamesStillExclude() {
        assertFalse(lowered("gbuffers_textured+composite", "gbuffers_textured"),
                "a canonical probe name must keep the program FP32");
        assertFalse(lowered("composite+ gbuffers_textured", "gbuffers_textured"),
                "an ASCII-space-padded probe name must keep the program FP32");
        assertFalse(lowered("composite+\tgbuffers_textured\u000b", "gbuffers_textured"),
                "a tab/newline-padded probe name must keep the program FP32");
        assertFalse(lowered(null, "gbuffers_skybasic"),
                "the static exclusion set must keep gbuffers_skybasic FP32");
        assertTrue(lowered("composite", "gbuffers_textured"),
                "a program the probe does not name must still be FP16-lowered");
    }
}
