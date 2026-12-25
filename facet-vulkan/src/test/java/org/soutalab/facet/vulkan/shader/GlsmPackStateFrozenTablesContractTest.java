package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link GlsmPackState#PER_FRAME_MEMBERS} is the shared per-frame block's
 * fixed std140 layout, in declaration order, iterated by the translator
 * for every program and read by {@code classify} for the contractual
 * type - but it was a public mutable {@code LinkedHashMap}, so any holder
 * could remove, retype or (remove + put) reorder a member for every
 * program after some had already declared the block.
 * {@code perFrameLayout} likewise handed out the layout table's own
 * offset/size array. Both tables are now frozen; contents, order and
 * classification are unchanged.
 */
class GlsmPackStateFrozenTablesContractTest {

    @Test
    void perFrameTableRefusesWritesAndKeepsDeclarationOrder() {
        assertEquals(List.of(
                        "modelViewMatrix", "modelViewMatrixInverse",
                        "projectionMatrix", "projectionMatrixInverse",
                        "textureMatrix", "normalMatrix",
                        "cameraPosition", "cameraUp",
                        "frameTime", "frameTimeCounter", "frameCounter",
                        "sunAngle", "shadowAngle"),
                List.copyOf(GlsmPackState.PER_FRAME_MEMBERS.keySet()));
        assertEquals("mat4", GlsmPackState.PER_FRAME_MEMBERS.get("modelViewMatrix"));
        assertEquals("mat3", GlsmPackState.PER_FRAME_MEMBERS.get("normalMatrix"));
        assertEquals("int", GlsmPackState.PER_FRAME_MEMBERS.get("frameCounter"));

        assertThrows(UnsupportedOperationException.class,
                () -> GlsmPackState.PER_FRAME_MEMBERS.put("modelViewMatrix", "vec4"));
        assertThrows(UnsupportedOperationException.class,
                () -> GlsmPackState.PER_FRAME_MEMBERS.remove("sunAngle"));
        assertThrows(UnsupportedOperationException.class,
                () -> GlsmPackState.PER_FRAME_MEMBERS.putAll(Map.of("extra", "float")));
        assertThrows(UnsupportedOperationException.class,
                GlsmPackState.PER_FRAME_MEMBERS::clear);

        assertEquals(GlsmPackState.Bucket.PER_FRAME,
                GlsmPackState.classify("modelViewMatrix", "mat4", 0));
        assertEquals(GlsmPackState.Bucket.DYNAMIC,
                GlsmPackState.classify("modelViewMatrix", "vec4", 0),
                "a same-named member of another type stays dynamic");
        assertEquals(GlsmPackState.Bucket.PER_PASS,
                GlsmPackState.classify("shadowModelView", "mat4", 0));
        assertEquals(13, GlsmPackState.PER_FRAME_MEMBERS.size());
    }

    @Test
    void handedOutLayoutIsACopy() {
        int[] layout = GlsmPackState.perFrameLayout("modelViewMatrix");
        assertArrayEquals(new int[]{0, 64}, layout);

        layout[0] = 4096;
        layout[1] = 4;

        assertArrayEquals(new int[]{0, 64},
                GlsmPackState.perFrameLayout("modelViewMatrix"),
                "writing the handed-out array must not move the shared block");
        assertNull(GlsmPackState.perFrameLayout("notASharedMember"));
    }
}
