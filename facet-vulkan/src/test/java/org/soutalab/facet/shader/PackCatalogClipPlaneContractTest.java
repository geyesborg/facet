package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
import org.soutalab.facet.shader.compiler.SpirvClipCullTrim;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;
import org.soutalab.facet.vulkan.pack.SpirvReflection;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pack catalog's clip-plane injection follows the device's clip
 * feature (FIX-ANDROID-LAYER8-2026-12-03, seat B2-alpha). The attribute
 * transform injects the {@code actinium_ClipPlane[8]} block into every
 * catalog vertex program - eight unconditional gl_ClipDistance writes at
 * main entry. On a clip-capable device those zero writes are load-bearing
 * (the R-358 seat: unwritten distances are undefined, and Intel ANV clips
 * on them), so the default form keeps them. On a device created without
 * shaderClipDistance (the 11T's Mali: maxClipDistances=0) the same block
 * is the one thing that declares ClipDistance 8 in the catalog 'shadow'
 * program, and the pipeline factory's gate refuses it on every frame -
 * while the pack route never feeds the plane uniforms, so the writes
 * could only ever have been the zero defaults. The pack compiler
 * therefore passes its device's {@code clipDistanceSupported} to the
 * patch, and this pins both directions: the flagged-off transform holds
 * no injection, its compiled module carries nothing beyond the compiler's
 * own single-element default declaration (which the disabled-feature
 * drop then removes, as it does for every catalog program), and the
 * default form keeps the zero writes.
 */
class PackCatalogClipPlaneContractTest {

    private static final String PLAIN_VSH = """
            #version 120
            void main() {
                gl_Position = gl_ProjectionMatrix * gl_ModelViewMatrix * gl_Vertex;
            }
            """;

    private static final String PLAIN_FSH = """
            #version 120
            void main() {
                gl_FragColor = vec4(1.0);
            }
            """;

    @Test
    void aDeviceWithoutClipDistancesGetsNoInjection() {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                PLAIN_VSH, null, PLAIN_FSH, InputAvailability.ALL, null, false);
        assertNotNull(transformed);
        String vsh = transformed.get(PatchShaderType.VERTEX);
        assertNotNull(vsh);
        assertTrue(vsh.contains("gl_Position"), vsh);
        assertFalse(vsh.contains("actinium_ClipPlane"),
                "the flagged-off transform must not declare the clip-plane uniforms: " + vsh);
        assertFalse(vsh.contains("gl_ClipDistance"),
                "the flagged-off transform must not inject gl_ClipDistance writes: " + vsh);

        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "shadow", vsh, transformed.get(PatchShaderType.FRAGMENT), null);
        assertNotNull(compiled);
        SpirvReflection.ClipCullUsage usage =
                SpirvReflection.clipCullUsage(compiled.spirv().vertexWords());
        assertTrue(usage.clipDistances() <= 1,
                "no eight-wide declaration survives: the compiler's own default is all that "
                        + "may remain, got " + usage.clipDistances());
        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                compiled.spirv(), false, false);
        SpirvReflection.ClipCullUsage droppedUsage =
                SpirvReflection.clipCullUsage(dropped.vertexWords());
        assertEquals(0, droppedUsage.clipDistances(),
                "the disabled-feature drop clears the default declaration, as for every "
                        + "catalog program on this device path");
        assertFalse(droppedUsage.usesClipDistance());
    }

    @Test
    void theDefaultFormKeepsTheZeroWrites() {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                PLAIN_VSH, null, PLAIN_FSH, InputAvailability.ALL, null);
        assertNotNull(transformed);
        String vsh = transformed.get(PatchShaderType.VERTEX);
        assertNotNull(vsh);
        assertTrue(vsh.contains("gl_ClipDistance[0] = 0.0"),
                "the R-358 zero initialization stays on the default form: " + vsh);
    }
}
