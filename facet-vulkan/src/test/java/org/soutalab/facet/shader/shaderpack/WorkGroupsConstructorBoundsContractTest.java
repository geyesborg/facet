package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ComputeDirectiveParser cut the constructor argument list out,
 * split it into a substring per argument, and trim-copied each
 * argument before a nested constructor repeated the same copies a
 * level down. The bounds form locates each argument in the
 * original value and cuts a scalar out once, when it is kept.
 * These pins hold the split, trim, padding and nested-count
 * rulings to the copied form's: flat, splat, composed and padded
 * forms land; empty, trailing-comma, wrong-type, wrong-count,
 * control/Unicode-padded and unbalanced forms stay refused whole,
 * keeping the earlier dispatch.
 */
class WorkGroupsConstructorBoundsContractTest {

    private static Vector3i workGroups(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", value));
        return source.getWorkGroups();
    }

    private static Vector2f workGroupsRender(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.VEC2, "workGroupsRender", value));
        return source.getWorkGroupRelative();
    }

    @Test
    void flatSplatAndPaddedFormsLand() {
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, 4, 2)"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(  8  ,\t4\n, 2 )"));
        assertEquals(new Vector3i(16, 16, 16), workGroups("ivec3(16)"));
        assertEquals(new Vector2f(0.5f, 0.25f), workGroupsRender("vec2( 0.5 , 0.25 )"));
        assertEquals(new Vector2f(0.5f, 0.5f), workGroupsRender("vec2(0.5)"));
    }

    @Test
    void composedFormsLand() {
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(ivec2(8, 4), 2)"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, ivec2(4, 2))"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3( ivec3( 8 , 4 , 2 ) )"));
        assertEquals(new Vector3i(8, 8, 2), workGroups("ivec3(ivec2(8), 2)"));
        assertEquals(new Vector2f(0.5f, 0.25f),
                workGroupsRender("vec2(vec2(0.5, 0.25))"));
    }

    @Test
    void malformedFormsStayRefused() {
        assertNull(workGroups("ivec3()"));
        assertNull(workGroups("ivec3(8, 4, 2,)"));
        assertNull(workGroups("ivec3(, 8, 4)"));
        assertNull(workGroups("ivec3(8,, 2)"));
        assertNull(workGroups("ivec3(8, 4"));
        assertNull(workGroups("ivec33(8, 4, 2)"));
        assertNull(workGroups("ivec3(vec2(8, 4), 2)"));
        assertNull(workGroups("ivec3(ivec2(8, 4, 2))"));
        assertNull(workGroups("ivec3(ivec3(8, 4))"));
        assertNull(workGroups("ivec3((8), 4, 2)"));
        assertNull(workGroupsRender("vec2(0.5, 0.25,)"));
    }

    @Test
    void controlAndUnicodePaddingStaysRefused() {
        assertNull(workGroups("ivec3(\u00018, 4, 2)"));
        assertNull(workGroups("ivec3(8\u2003, 4, 2)"));
        assertNull(workGroups("ivec3(\u00a08, 4, 2)"));
    }

    @Test
    void refusedFormKeepsEarlierValue() {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 4, 2)"));
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups",
                        "ivec3(ivec2(8, 4), 2,)"));
        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
    }
}
