package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.ShaderStage;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The image-qualifier contract (bug-hunt C4-01, remainder after the
 * geometry-and-images landing): a storage image the source spells a
 * layout for is lowered with its format qualifier preserved, an image
 * declared with memory qualifiers parses as the image it is, and the
 * compute entry accepts the 1D/2D/3D storage-image family. Before this
 * contract, any {@code layout(...)} on an image refused the whole pack
 * at activation (a storage image written without a format qualifier
 * does not compile, so real packs spell one), the compute entry refused
 * every image type but the 2D trio, and {@code uniform writeonly
 * image2D x;} mis-parsed - {@code writeonly} filed as the type - so the
 * image never reached the interface at all.
 */
class PackImageQualifierContractTest {

    @Test
    void vertexStageLaidOutImageKeepsItsFormat() {
        String vertex = """
                #version 120
                layout(r32ui) uniform uimage3D volume;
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
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vertex, fragment);
        assertTrue(lowered.ok(), lowered.failure());
        ModGlslTranslator.ImageBinding image = lowered.images().stream()
                .filter(i -> i.name().equals("volume")).findFirst().orElseThrow();
        assertEquals("r32ui", image.format(), "the source's format qualifier is preserved");
        assertTrue(lowered.vertex().contains(", r32ui) uniform uimage3D"), lowered.vertex());

        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "vertex_image_format", vertex, fragment, null);
        DescriptorBindingPlan.Binding planImage = compiled.bindings().bindings().stream()
                .filter(b -> b.kind() == DescriptorBindingPlan.Kind.STORAGE_IMAGE)
                .findFirst().orElseThrow();
        assertTrue(planImage.stages().contains(ShaderStage.VERTEX),
                "the vertex stage's image is not visible to the vertex stage in the plan");
        assertTrue(planImage.stages().contains(ShaderStage.FRAGMENT),
                "the plan's image lost its fragment visibility");
    }

    @Test
    void fragmentImagesKeepFormatAndMemoryQualifiers() {
        String vertex = """
                #version 120
                void main() {
                    gl_Position = vec4(0.0);
                }
                """;
        String fragment = """
                #version 120
                layout(rgba8) uniform image2D dest;
                uniform writeonly image2D scratch;
                void main() {
                    imageStore(dest, ivec2(0), vec4(1.0));
                    imageStore(scratch, ivec2(0), vec4(0.5));
                    gl_FragData[0] = vec4(1.0);
                }
                """;
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vertex, fragment);
        assertTrue(lowered.ok(), lowered.failure());
        ModGlslTranslator.ImageBinding dest = lowered.images().stream()
                .filter(i -> i.name().equals("dest")).findFirst().orElseThrow();
        assertEquals("rgba8", dest.format());
        ModGlslTranslator.ImageBinding scratch = lowered.images().stream()
                .filter(i -> i.name().equals("scratch")).findFirst().orElseThrow();
        assertNull(scratch.format(), "an image declared bare stays formatless");
        assertEquals("writeonly", scratch.memoryQualifiers(),
                "the memory qualifier the source declared rides the binding");
        assertTrue(lowered.fragment().contains(", rgba8) uniform image2D"), lowered.fragment());
        assertTrue(lowered.fragment().contains("uniform writeonly image2D"), lowered.fragment());

        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "fragment_image_qualifiers", vertex, fragment, null);
        long planImages = compiled.bindings().bindings().stream()
                .filter(b -> b.kind() == DescriptorBindingPlan.Kind.STORAGE_IMAGE).count();
        assertEquals(2, planImages, "both fragment images are in the plan");
    }

    @Test
    void computeEntryAcceptsLaidOutImagesAcrossTheFamily() {
        String compute = """
                #version 450
                layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
                layout(r32ui) uniform uimage3D volume;
                layout(rgba16f) uniform writeonly image2D dest;
                void main() {
                    uint v = imageLoad(volume, ivec3(0)).x;
                    imageStore(dest, ivec2(0), vec4(float(v)));
                }
                """;
        ModGlslTranslator.Result lowered = ModGlslTranslator.translateComputeDirect(compute);
        assertTrue(lowered.ok(), lowered.failure());
        assertEquals(2, lowered.images().size(), "both compute images are harvested");
        assertEquals("r32ui", lowered.images().get(0).format());
        assertEquals("rgba16f", lowered.images().get(1).format());
        assertEquals("writeonly", lowered.images().get(1).memoryQualifiers());
        assertTrue(lowered.vertex().contains(
                "layout(set = 1, binding = 0, r32ui) uniform uimage3D"), lowered.vertex());
        assertTrue(lowered.vertex().contains(", rgba16f) uniform writeonly image2D"),
                lowered.vertex());
    }

    @Test
    void memoryQualifierBeforeTheStorageQualifierParsesAsTheImage() {
        // Complementary's voxelization seat: GLSL leaves qualifier order
        // free and the pack writes the memory qualifier first. Before this
        // contract the declaration parse started at the `uniform` inside
        // that spelling, extracted the declaration's tail, and left the
        // renamed qualifier behind as a bare identifier - the translated
        // shadow vertex stage died in shaderc on it (Run 4-2, VERYHIGH).
        String vertex = """
                #version 120
                writeonly uniform uimage3D voxel_img;
                void main() {
                    imageStore(voxel_img, ivec3(0), uvec4(1));
                    gl_Position = vec4(0.0);
                }
                """;
        String fragment = """
                #version 120
                void main() {
                    gl_FragData[0] = vec4(1.0);
                }
                """;
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vertex, fragment);
        assertTrue(lowered.ok(), lowered.failure());
        ModGlslTranslator.ImageBinding voxel = lowered.images().stream()
                .filter(i -> i.name().equals("voxel_img")).findFirst().orElseThrow();
        assertEquals("writeonly", voxel.memoryQualifiers(),
                "the memory qualifier the source declared rides the binding");
        assertFalse(lowered.vertex().contains("facet_r_writeonly"),
                "no bare renamed qualifier token is left behind: " + lowered.vertex());
        assertTrue(lowered.vertex().contains("uniform writeonly uimage3D"), lowered.vertex());

        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "vertex_image_prefix_qualifier", vertex, fragment, null);
        long planImages = compiled.bindings().bindings().stream()
                .filter(b -> b.kind() == DescriptorBindingPlan.Kind.STORAGE_IMAGE).count();
        assertEquals(1, planImages, "the prefix-qualified image is in the plan");
    }

    @Test
    void computeEntryAcceptsMemoryQualifierBeforeTheStorageQualifier() {
        // The same spelling in the compute seat (Complementary's
        // shadowcomp floodfill images): the direct route shares the
        // declaration parse, so it carries the same contract.
        String compute = """
                #version 450
                layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
                writeonly uniform image3D floodfill_img;
                void main() {
                    imageStore(floodfill_img, ivec3(0), vec4(1.0));
                }
                """;
        ModGlslTranslator.Result lowered = ModGlslTranslator.translateComputeDirect(compute);
        assertTrue(lowered.ok(), lowered.failure());
        assertEquals(1, lowered.images().size(), "the compute image is harvested");
        assertEquals("writeonly", lowered.images().get(0).memoryQualifiers());
        assertFalse(lowered.vertex().contains("facet_r_writeonly"),
                "no bare renamed qualifier token is left behind: " + lowered.vertex());
    }

    @Test
    void bareLayoutTokenOnAnImageIsStillRefused() {
        String vertex = """
                #version 120
                void main() {
                    gl_Position = vec4(0.0);
                }
                """;
        String fragment = """
                #version 120
                layout(foo) uniform image2D dest;
                void main() {
                    imageStore(dest, ivec2(0), vec4(1.0));
                    gl_FragData[0] = vec4(1.0);
                }
                """;
        // The refusal narrowed, it did not vanish: a layout token that is
        // neither a format nor an assignment is not a spelling this
        // lowering can carry, and dropping it silently could change the
        // image's type - so it refuses, naming the image and the token.
        ModGlslTranslator.Result lowered = ModGlslTranslator.translatePack(vertex, fragment);
        assertFalse(lowered.ok());
        assertTrue(lowered.failure().contains("dest"), lowered.failure());
        assertTrue(lowered.failure().contains("foo"), lowered.failure());
    }
}
