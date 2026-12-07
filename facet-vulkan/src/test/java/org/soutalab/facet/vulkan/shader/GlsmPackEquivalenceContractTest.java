package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The GLSM pack layout's byte equivalence (0.3 harvest S5-T04), pinned at the current layout's pure
 * seams.
 * <p>
 * The 0.3 test drove an incremental byte packer end to end; the current pack path is GPU-backed, so
 * the equivalence is pinned where the bytes are decided: the std140 table in
 * {@link ModGlslTranslator#std140} (the layout every extracted member is placed by), the shared
 * per-frame block in {@link GlsmPackState} - whose published offsets must equal an independent
 * std140 walk over its own member table, member for member - and the classification guards that
 * decide which bucket a member may be extracted into at all. A member whose declared type or shape
 * differs from the shared table's is dynamic, never silently packed at the shared offset.
 */
class GlsmPackEquivalenceContractTest {

    @Test
    void theStd140TableIsTheRecordedOne() {
        assertArrayEquals(new int[] {4, 4}, ModGlslTranslator.std140("float", 0));
        assertArrayEquals(new int[] {4, 4}, ModGlslTranslator.std140("int", 0));
        assertArrayEquals(new int[] {4, 4}, ModGlslTranslator.std140("uint", 0));
        assertArrayEquals(new int[] {4, 4}, ModGlslTranslator.std140("bool", 0));
        assertArrayEquals(new int[] {8, 8}, ModGlslTranslator.std140("vec2", 0));
        assertArrayEquals(new int[] {16, 12}, ModGlslTranslator.std140("vec3", 0),
                "a vec3 aligns to 16 but occupies 12: the next member starts at the aligned offset");
        assertArrayEquals(new int[] {16, 16}, ModGlslTranslator.std140("vec4", 0));
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("mat2", 0));
        assertArrayEquals(new int[] {16, 48}, ModGlslTranslator.std140("mat3", 0));
        assertArrayEquals(new int[] {16, 64}, ModGlslTranslator.std140("mat4", 0));
        assertArrayEquals(new int[] {8, 8}, ModGlslTranslator.std140("double", 0));
        assertArrayEquals(new int[] {32, 24}, ModGlslTranslator.std140("dvec3", 0));
    }

    @Test
    void arrayStrideIsTheElementAlignmentRoundedToSixteen() {
        assertArrayEquals(new int[] {16, 48}, ModGlslTranslator.std140("float", 3),
                "three floats stride 16 each in an array, not 4");
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("vec3", 2));
        assertThrows(IllegalArgumentException.class, () -> ModGlslTranslator.std140("sampler2D", 0),
                "a type with no std140 layout is refused, not guessed");
    }

    @Test
    void theSharedPerFrameBlockMatchesAnIndependentStd140Walk() {
        int cursor = 0;
        for (Map.Entry<String, String> member : GlsmPackState.PER_FRAME_MEMBERS.entrySet()) {
            int[] alignSize = ModGlslTranslator.std140(member.getValue(), 0);
            int offset = (cursor + alignSize[0] - 1) / alignSize[0] * alignSize[0];
            int[] layout = GlsmPackState.perFrameLayout(member.getKey());
            assertNotNull(layout, "every shared member has a published layout: " + member.getKey());
            assertEquals(offset, layout[0], "offset of " + member.getKey());
            assertEquals(alignSize[1], layout[1], "size of " + member.getKey());
            cursor = offset + alignSize[1];
        }
        assertEquals((cursor + 15) / 16 * 16, GlsmPackState.PER_FRAME_BLOCK_BYTES,
                "the block is the walk's end rounded up to the std140 block alignment");
    }

    @Test
    void classificationRefusesShapesThatDoNotMatchTheSharedTable() {
        assertEquals(GlsmPackState.Bucket.PER_FRAME,
                GlsmPackState.classify("modelViewMatrix", "mat4", 0));
        assertEquals(GlsmPackState.Bucket.PER_FRAME,
                GlsmPackState.classify("frameCounter", "int", 0));
        assertEquals(GlsmPackState.Bucket.PER_PASS,
                GlsmPackState.classify("shadowModelView", "mat4", 0));
        assertEquals(GlsmPackState.Bucket.PER_TICK,
                GlsmPackState.classify("worldTime", "float", 0));
        assertEquals(GlsmPackState.Bucket.REGION,
                GlsmPackState.classify("chunkOffset", "vec3", 0));
        assertEquals(GlsmPackState.Bucket.REGION,
                GlsmPackState.classify("u_RegionOffset", "vec4", 0));

        assertEquals(GlsmPackState.Bucket.DYNAMIC,
                GlsmPackState.classify("modelViewMatrix", "mat3", 0),
                "a shared name with the wrong type is not the shared member");
        assertEquals(GlsmPackState.Bucket.DYNAMIC,
                GlsmPackState.classify("modelViewMatrix", "mat4", 2),
                "an array of a shared member is not the shared member");
        assertEquals(GlsmPackState.Bucket.DYNAMIC,
                GlsmPackState.classify("chunkOffset", "mat4", 0),
                "a region name in matrix shape is refused extraction");
        assertEquals(GlsmPackState.Bucket.DYNAMIC,
                GlsmPackState.classify("chunkOffset", "vec3", 1),
                "a region name as an array is refused extraction");
        assertEquals(GlsmPackState.Bucket.DYNAMIC,
                GlsmPackState.classify("someModUniform", "vec4", 0),
                "an unknown name stays dynamic");
    }
}
