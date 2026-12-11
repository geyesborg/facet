package org.soutalab.facet.glcompat.backend;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The declared-input reconciliation of the draw assembler's vertex layouts
 * (fp2 rerun #11, VUID-VkGraphicsPipelineCreateInfo-Input-08733). The
 * pipeline's vertex input is described by the data's real formats - width
 * and component count are the guest's bytes - but Vulkan also requires the
 * format's numeric type to match the shader's declared input at the
 * location, where GL silently applies its pointer conversion rules. The
 * run measured the unreconciled shape twice in one program: location 1
 * carried R32_UINT against a declared sint32 input, location 4 carried
 * R8G8B8A8_UINT against a declared vec3 of float32.
 *
 * <p>The split pinned here: the data keeps the width and the count, the
 * declaration takes the numeric class. An integer tag flips signedness (the
 * guest's bits are delivered unchanged, GL's integer-pointer delivery);
 * integral data feeding a float input takes the SCALED form (GL's pointer
 * conversion of the value to float). Every reconciled format has the same
 * byte size as the data format it replaces, so neither arrangement's
 * offsets move - the cases assert that property implicitly by construction
 * of the counterpart tables and explicitly for the two measured shapes.
 */
class DirectGlVertexInputReconcileTest {

    @Test
    void theTwoMeasuredShapesReconcile() {
        // Location 1 of the fp2 program: unsigned-int data, declared int input.
        assertEquals(VK10.VK_FORMAT_R32_SINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_UINT, "int"));
        // Location 4: a packed ubyte4, declared vec3 float input.
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_USCALED,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R8G8B8A8_UINT, "vec3"));
    }

    @Test
    void integerTagsFlipSignednessToTheDeclaration() {
        assertEquals(VK10.VK_FORMAT_R32_UINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_SINT, "uint"));
        assertEquals(VK10.VK_FORMAT_R16G16_SINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R16G16_UINT, "ivec2"));
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R8G8B8A8_SINT, "uvec4"));
    }

    @Test
    void integralDataFeedingAFloatInputTakesTheScaledForm() {
        assertEquals(VK10.VK_FORMAT_R8G8_SSCALED,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R8G8_SINT, "float"));
        assertEquals(VK10.VK_FORMAT_R16G16B16_USCALED,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R16G16B16_UINT, "vec3"));
    }

    @Test
    void alreadyMatchingShapesPassThrough() {
        assertEquals(VK10.VK_FORMAT_R32_SFLOAT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_SFLOAT, "vec3"));
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UNORM,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R8G8B8A8_UNORM, "vec4"));
        assertEquals(VK10.VK_FORMAT_R32_UINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_UINT, "uint"));
        assertEquals(VK10.VK_FORMAT_R32_SINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_SINT, "int"));
        assertEquals(VK10.VK_FORMAT_R8_UINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R8_UINT, null));
    }

    @Test
    void shapesWithNoVertexFormatStayAsTheDataTableMadeThem() {
        // 32-bit integral data feeding a float input: no R32 SCALED form exists.
        assertEquals(VK10.VK_FORMAT_R32_UINT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_UINT, "vec3"));
        // Float data feeding an integer input: no format converts float to int.
        assertEquals(VK10.VK_FORMAT_R32_SFLOAT,
                DirectGlDrawAssembler.reconcileWithDeclaredInput(VK10.VK_FORMAT_R32_SFLOAT, "int"));
    }

    @Test
    void bothArrangementsRouteThroughTheReconciliation() throws Exception {
        // The routing proven by outcome rather than source shape: build one attribute whose data
        // format disagrees with the declaration's numeric class, run both arrangement builders,
        // and read the reconciled format out of what each returns. R32_UINT data against a
        // declared int input must leave both builders as R32_SINT - an unreconciled arrangement
        // would carry the data's UINT form. The seats are private statics and ResolvedAttrib a
        // private record, so the drive is reflective; both live in this package's assembler.
        Class<?> resolved = Class.forName(
                "org.soutalab.facet.glcompat.backend.DirectGlDrawAssembler$ResolvedAttrib");
        java.lang.reflect.Constructor<?> ctor = resolved.getDeclaredConstructor(
                int.class, int.class, int.class, int.class, boolean.class,
                boolean.class, int.class, long.class, boolean.class, int.class);
        ctor.setAccessible(true);
        // index 0, buffer 1, one 32-bit component of GL_UNSIGNED_INT (0x1405), no normalize,
        // integer pointer, stride 4, offset 0, not generic, divisor 0.
        Object attrib = ctor.newInstance(0, 1, 1, 0x1405, false, true, 4, 0L, false, 0);
        java.util.List<Object> attribs = java.util.List.of(attrib);
        java.util.Map<Integer, String> declared = java.util.Map.of(0, "int");

        java.lang.reflect.Method layoutOf = DirectGlDrawAssembler.class.getDeclaredMethod(
                "layoutOf", java.util.List.class, java.util.Map.class);
        layoutOf.setAccessible(true);
        java.lang.reflect.Method paddedLayoutOf = DirectGlDrawAssembler.class.getDeclaredMethod(
                "paddedLayoutOf", java.util.List.class, java.util.Map.class);
        paddedLayoutOf.setAccessible(true);

        Object canonical = layoutOf.invoke(null, attribs, declared);
        Object padded = paddedLayoutOf.invoke(null, attribs, declared);
        assertEquals(VK10.VK_FORMAT_R32_SINT, formatOfFirst(canonical),
                "the canonical arrangement's layout is reconciled");
        assertEquals(VK10.VK_FORMAT_R32_SINT, formatOfFirst(padded),
                "the repack arrangement's layout is reconciled");

        // And the negative control through the same drive: a matching declaration passes the
        // data's format through unchanged in both arrangements.
        java.util.Map<Integer, String> matching = java.util.Map.of(0, "uint");
        assertEquals(VK10.VK_FORMAT_R32_UINT, formatOfFirst(layoutOf.invoke(null, attribs, matching)),
                "a matching declaration is not rewritten in the canonical arrangement");
        assertEquals(VK10.VK_FORMAT_R32_UINT, formatOfFirst(paddedLayoutOf.invoke(null, attribs, matching)),
                "a matching declaration is not rewritten in the repack arrangement");
    }

    private static int formatOfFirst(Object attribDescArray) throws Exception {
        Object first = java.lang.reflect.Array.get(attribDescArray, 0);
        java.lang.reflect.Method format = first.getClass().getDeclaredMethod("vkFormat");
        format.setAccessible(true);
        return (Integer) format.invoke(first);
    }

    // -- helpers ----------------------------------------------------------------

    /** The slice of {@code source} from the method's declaration to the next member's. */
    private static String methodBody(String source, String declaration, String nextMember) {
        int start = source.indexOf(declaration);
        assertTrue(start >= 0, "declaration present: " + declaration);
        int end = source.indexOf(nextMember, start);
        assertTrue(end > start, "next member present after " + declaration + ": " + nextMember);
        return source.substring(start, end);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
