package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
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
 * The pack catalog route carries no GL clip-plane emulation
 * (FIX-ANDROID-LAYER8-2026-12-03, seat B2-alpha). The attribute transform
 * used to inject the {@code actinium_ClipPlane[8]} emulation into every
 * catalog vertex program - eight unconditional gl_ClipDistance writes at
 * main entry - so on a device created without shaderClipDistance (the 11T's
 * Mali: maxClipDistances=0) every catalog program, the pack's shadow
 * program first, declared ClipDistance 8 the pipeline factory's gate had
 * to refuse. The emulation only means anything where glcompat's
 * CompatUniformManager feeds the planes - the direct-GL route, which keeps
 * it; a pack program's uniforms are the pack layout's and never carry
 * those names, so in the catalog the writes were inert zeros whose only
 * effect was the declaration. The catalog parameters now turn the
 * emulation off, and this pins the outcome at both levels: the transformed
 * source holds no injection, and the compiled module declares no clip
 * distance at all.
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
    void theCatalogTransformInjectsNoClipPlanes() {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                PLAIN_VSH, null, PLAIN_FSH, InputAvailability.ALL);
        assertNotNull(transformed);
        String vsh = transformed.get(PatchShaderType.VERTEX);
        assertNotNull(vsh);
        assertTrue(vsh.contains("gl_Position"), vsh);
        assertFalse(vsh.contains("actinium_ClipPlane"),
                "the catalog route must not declare the clip-plane emulation uniforms: " + vsh);
        assertFalse(vsh.contains("gl_ClipDistance"),
                "the catalog route must not inject gl_ClipDistance writes: " + vsh);

        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "shadow", vsh, transformed.get(PatchShaderType.FRAGMENT), null);
        assertNotNull(compiled);
        SpirvReflection.ClipCullUsage usage =
                SpirvReflection.clipCullUsage(compiled.spirv().vertexWords());
        assertEquals(0, usage.clipDistances(),
                "a catalog program compiled from a clip-free source declares no clip distance");
        assertFalse(usage.usesClipDistance());
    }
}
