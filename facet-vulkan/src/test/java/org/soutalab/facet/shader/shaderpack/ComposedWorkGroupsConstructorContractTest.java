package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * GLSL builds an ivec3 from smaller vectors
 * (const ivec3 workGroups = ivec3(ivec2(8, 4), 2);), and a vec2
 * from a vec2. ComputeDirectiveParser split the argument list on
 * every comma and required exactly 3 (or 2) scalar parts, so a
 * composed constructor counted as two parts and was refused,
 * keeping the default dispatch. These pins run the composed forms
 * through the real parser; wrong totals, trailing commas and
 * wrong nested types stay refused whole, keeping the earlier
 * value.
 */
class ComposedWorkGroupsConstructorContractTest {

    private static ConstDirectiveParser.ConstDirective directive(
            ConstDirectiveParser.Type type, String key, String value) {
        return new ConstDirectiveParser.ConstDirective(type, key, value);
    }

    private static Vector3i workGroups(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", value));
        return source.getWorkGroups();
    }

    private static Vector2f workGroupsRender(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                directive(ConstDirectiveParser.Type.VEC2, "workGroupsRender", value));
        return source.getWorkGroupRelative();
    }

    @Test
    void composedWorkGroupsLand() {
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(ivec2(8, 4), 2)"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, ivec2(4, 2))"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(ivec3(8, 4, 2))"));
        assertEquals(new Vector3i(8, 8, 2), workGroups("ivec3(ivec2(8), 2)"));
    }

    @Test
    void flatAndSplatNeighboursUnchanged() {
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, 4, 2)"));
        assertEquals(new Vector3i(4, 4, 4), workGroups("ivec3(4)"));
        assertEquals(new Vector2f(0.5f, 0.25f), workGroupsRender("vec2(0.5, 0.25)"));
        assertEquals(new Vector2f(0.5f, 0.5f), workGroupsRender("vec2(0.5)"));
    }

    @Test
    void composedWorkGroupsRenderLands() {
        assertEquals(new Vector2f(0.5f, 0.25f), workGroupsRender("vec2(vec2(0.5, 0.25))"));
    }

    @Test
    void malformedComposedFormsStayRefused() {
        assertNull(workGroups("ivec3(ivec2(8, 4))"));
        assertNull(workGroups("ivec3(ivec2(8, 4), 2,)"));
        assertNull(workGroups("ivec3(vec3(8.0, 4.0, 2.0))"));
        assertNull(workGroups("ivec3(ivec2(8, 4), 2, 1)"));
        assertNull(workGroupsRender("vec2(ivec2(1, 1))"));
        assertNull(workGroupsRender("vec2(vec2(0.5, 0.25),)"));
    }

    @Test
    void refusedComposedFormKeepsEarlierValue() {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 4, 2)"));
        ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(ivec2(0, 4), 2)"));
        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
    }
}
