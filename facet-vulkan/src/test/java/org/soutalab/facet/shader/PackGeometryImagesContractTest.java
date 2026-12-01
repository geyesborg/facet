package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.core.shader.ShaderStage;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
import org.soutalab.facet.vulkan.pack.SpirvReflection;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The geometry-and-images contract (Complementary audit INT-03 / INT-04):
 * a program's geometry stage is compiled into the bundle's third module
 * against the same interface the vertex and fragment stages lower to, and
 * storage images lower across the whole type family in every graphics
 * stage. Before this bundle the pack compiler handed the geometry source
 * to a compiler that discarded it, and the translator refused every image
 * type but the 2D trio and every image declared in the vertex stage.
 */
class PackGeometryImagesContractTest {

    // The vertex-side and fragment-side names differ on purpose: one shader
    // may not declare a loose input and a loose output under the same name
    // (glslang: redefinition, on the desktop dialect as much as on Vulkan),
    // so a passthrough geometry stage reads v-prefixed inputs and writes the
    // fragment stage's names.
    private static final String PASSTHROUGH_VSH = """
            #version 120
            varying vec2 vTexcoord;
            varying vec3 vTint;
            void main() {
                vTexcoord = gl_MultiTexCoord0.xy;
                vTint = gl_Color.rgb;
                gl_Position = ftransform();
            }
            """;

    private static final String PASSTHROUGH_GSH = """
            #version 330
            layout(triangles) in;
            layout(triangle_strip, max_vertices = 3) out;
            uniform float gain;
            in vec2 vTexcoord[];
            in vec3 vTint[];
            out vec2 texcoord;
            out vec3 tint;
            void main() {
                for (int i = 0; i < 3; i++) {
                    texcoord = vTexcoord[i];
                    tint = vTint[i] * gain;
                    gl_Position = gl_in[i].gl_Position;
                    EmitVertex();
                }
                EndPrimitive();
            }
            """;

    private static final String PASSTHROUGH_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec3 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * vec4(tint, 1.0);
            }
            """;

    @Test
    void geometryStageCompilesIntoTheBundleAndThePlan() {
        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "gbuffers_geometry", PASSTHROUGH_VSH, PASSTHROUGH_FSH, PASSTHROUGH_GSH);
        assertNotNull(compiled);
        assertTrue(compiled.spirv().hasGeometry(), "the bundle carries no geometry module");
        assertEquals(SpirvModuleBundle.SPIRV_MAGIC, compiled.spirv().geometryWords()[0]);

        // Every binding the plan declares is visible to the geometry stage:
        // the geometry module reads the sampler and the shared block too.
        for (DescriptorBindingPlan.Binding binding : compiled.bindings().bindings()) {
            assertTrue(binding.stages().contains(ShaderStage.GEOMETRY),
                    "binding " + binding.binding() + " (" + binding.kind()
                            + ") is not visible to the geometry stage");
        }
        // And every descriptor the geometry SPIR-V declares is in the plan.
        Set<Integer> planBindings = new TreeSet<>();
        for (DescriptorBindingPlan.Binding binding : compiled.bindings().bindings()) {
            planBindings.add(binding.binding());
        }
        for (SpirvReflection.DescriptorVariable variable
                : SpirvReflection.reflect(compiled.spirv().geometryWords()).descriptors()) {
            assertTrue(planBindings.contains(variable.binding()),
                    "geometry SPIR-V binding " + variable.binding() + " is not in the plan");
        }
    }

    @Test
    void geometryLoweringSharesTheVertexFragmentInterface() {
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(
                PASSTHROUGH_VSH, PASSTHROUGH_FSH, PASSTHROUGH_GSH);
        assertTrue(lowered.ok(), lowered.failure());
        assertNotNull(lowered.geometry());

        // The geometry-only uniform merged into the one shared block.
        assertTrue(lowered.uniforms().stream().anyMatch(m -> m.name().equals("gain")),
                "the geometry stage's uniform is not a member of the shared block");

        // Inputs sit at the vertex outputs' locations, outputs at the
        // fragment inputs' locations (the fragment names are synthesized
        // vertex outputs after the two real ones, so they continue the run).
        assertTrue(lowered.geometry().contains("layout(location = 0) in vec2 vTexcoord[];"),
                lowered.geometry());
        assertTrue(lowered.geometry().contains("layout(location = 1) in vec3 vTint[];"),
                lowered.geometry());
        assertTrue(lowered.geometry().contains("layout(location = 2) out vec2 texcoord;"),
                lowered.geometry());
        assertTrue(lowered.geometry().contains("layout(location = 3) out vec3 tint;"),
                lowered.geometry());

        // The depth remap moved to the emit seat: the vertex wrapper no longer
        // remaps (its outputs feed the geometry stage in GL depth range), and
        // every emitted vertex passes through the remapping wrapper.
        assertFalse(lowered.vertex().contains("gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5"),
                lowered.vertex());
        assertTrue(lowered.geometry().contains("void facet_emitVertex()"), lowered.geometry());
        assertTrue(lowered.geometry().contains(
                "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;"), lowered.geometry());
        // The body's own emission calls were rewritten onto the wrapper: the
        // one bare EmitVertex() left in the text is the wrapper's own call.
        assertEquals(1, lowered.geometry().split("EmitVertex\\(\\)", -1).length - 1,
                lowered.geometry());
        assertTrue(lowered.geometry().contains("facet_emitVertex();"), lowered.geometry());
    }

    @Test
    void geometryStageLowersAgainstAPlanLayoutCarryingItsOwnUniform() {
        // The layout the harvest would build for this program: the matrix the
        // vertex stage's ftransform lowers to, then the geometry stage's own
        // gain, in std140 order.
        PackUniformLayout layout = new PackUniformLayout(List.of(
                new PackUniformLayout.UniformField("facet_ModelViewProjectionMatrix",
                        PackUniformLayout.UniformType.MAT4, 0, 64),
                new PackUniformLayout.UniformField("gain",
                        PackUniformLayout.UniformType.FLOAT, 64, 4)),
                80);
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(
                PASSTHROUGH_VSH, PASSTHROUGH_FSH, PASSTHROUGH_GSH, layout);
        assertTrue(lowered.ok(), lowered.failure());
        assertNotNull(lowered.geometry());
        assertTrue(lowered.geometry().contains("gain"), lowered.geometry());
    }

    @Test
    void geometryInterfaceBlocksFlattenAcrossTheStageBoundary() {
        String vertex = """
                #version 330
                layout(location = 0) in vec3 pos;
                out VS_OUT { vec2 uv; vec3 col; } vs_out;
                void main() {
                    vs_out.uv = pos.xy;
                    vs_out.col = pos;
                    gl_Position = vec4(pos, 1.0);
                }
                """;
        String geometry = """
                #version 330
                layout(triangles) in;
                layout(triangle_strip, max_vertices = 3) out;
                in VS_OUT { vec2 uv; vec3 col; } v[];
                out vec2 uv;
                out vec3 col;
                void main() {
                    for (int i = 0; i < 3; i++) {
                        uv = v[i].uv;
                        col = v[i].col;
                        gl_Position = gl_in[i].gl_Position;
                        EmitVertex();
                    }
                    EndPrimitive();
                }
                """;
        String fragment = """
                #version 120
                varying vec2 uv;
                varying vec3 col;
                void main() {
                    gl_FragData[0] = vec4(col, 1.0) + vec4(uv, 0.0, 0.0);
                }
                """;
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vertex, fragment, geometry);
        assertTrue(lowered.ok(), lowered.failure());
        assertNotNull(lowered.geometry());
        assertTrue(lowered.geometry().contains("in vec2 VS_OUT_uv[];"), lowered.geometry());
        assertTrue(lowered.geometry().contains("in vec3 VS_OUT_col[];"), lowered.geometry());
        assertTrue(lowered.geometry().contains("VS_OUT_uv[i]"), lowered.geometry());

        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "block_geometry", vertex, fragment, geometry);
        assertTrue(compiled.spirv().hasGeometry());
    }

    @Test
    void geometryRefusalsAreNamed() {
        // An input no vertex output feeds.
        String orphanInput = PASSTHROUGH_GSH.replace("in vec3 vTint[];", "in vec3 missing[];");
        ModGlslTranslator.Result orphan = ModGlslTranslator.translatePack(
                PASSTHROUGH_VSH, PASSTHROUGH_FSH, orphanInput);
        assertFalse(orphan.ok());
        assertTrue(orphan.failure().contains("missing"), orphan.failure());

        // A fragment varying the geometry stage does not write: the direct
        // vertex-to-fragment path no longer exists, so this is a refusal.
        String droppedOutput = PASSTHROUGH_GSH.replace("out vec3 tint;\n", "")
                .replace("tint = vTint[i] * gain;", "");
        ModGlslTranslator.Result dropped = ModGlslTranslator.translatePack(
                PASSTHROUGH_VSH, PASSTHROUGH_FSH, droppedOutput);
        assertFalse(dropped.ok());
        assertTrue(dropped.failure().contains("tint")
                && dropped.failure().contains("not written by the geometry stage"), dropped.failure());

        // An input not spelled as a per-vertex array.
        String scalarInput = PASSTHROUGH_GSH.replace("in vec2 vTexcoord[];", "in vec2 vTexcoord;");
        ModGlslTranslator.Result scalar = ModGlslTranslator.translatePack(
                PASSTHROUGH_VSH, PASSTHROUGH_FSH, scalarInput);
        assertFalse(scalar.ok());
        assertTrue(scalar.failure().contains("vTexcoord"), scalar.failure());
    }

    @Test
    void vertexStageImageProgramPlansTheImageForTheVertexStage() {
        String vertex = """
                #version 120
                uniform uimage3D volume;
                void main() {
                    gl_Position = vec4(float(imageLoad(volume, ivec3(0)).x) * 0.0);
                }
                """;
        String fragment = """
                #version 120
                void main() {
                    gl_FragData[0] = vec4(1.0);
                }
                """;
        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "vertex_image", vertex, fragment, null);
        DescriptorBindingPlan.Binding image = compiled.bindings().bindings().stream()
                .filter(b -> b.kind() == DescriptorBindingPlan.Kind.STORAGE_IMAGE)
                .findFirst().orElseThrow();
        assertTrue(image.stages().contains(ShaderStage.VERTEX),
                "the vertex stage's image is not visible to the vertex stage in the plan");
        assertTrue(image.stages().contains(ShaderStage.FRAGMENT),
                "the plan's image lost its fragment visibility");
    }
}
