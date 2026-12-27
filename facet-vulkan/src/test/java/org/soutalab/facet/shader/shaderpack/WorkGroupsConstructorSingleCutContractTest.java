package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * flattenConstructor cut the text after the constructor name,
 * trimmed that copy, then stripped the parentheses off the trimmed
 * copy: three copies of the argument list per constructor level,
 * nested levels included. The trim bounds are now found in place
 * in the value and the argument list is cut once. These pins run
 * padded, nested and malformed forms through the real parser,
 * with the same accept/refuse rulings as before.
 */
class WorkGroupsConstructorSingleCutContractTest {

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
    void paddedAndNestedFormsLand() {
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, 4, 2)"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3 \t(8, 4, 2) \n"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(ivec2 (8, 4), 2)"));
        assertEquals(new Vector3i(4, 4, 4), workGroups("ivec3(4)"));
        assertEquals(new Vector2f(0.5f, 0.25f), workGroupsRender("vec2 (0.5, 0.25) "));
    }

    @Test
    void malformedFormsStayRefused() {
        assertNull(workGroups("ivec3"));
        assertNull(workGroups("ivec3 "));
        assertNull(workGroups("ivec3("));
        assertNull(workGroups("ivec3)"));
        assertNull(workGroups("ivec3()"));
        assertNull(workGroups("ivec3( )"));
        assertNull(workGroups("ivec3x(8, 4, 2)"));
        assertNull(workGroups("ivec3(8, 4, 2"));
        assertNull(workGroups("ivec3(8, 4, 2))"));
        assertNull(workGroupsRender("vec2("));
    }

    @Test
    void nonAsciiPaddingStaysRefused() {
        assertNull(workGroups("ivec3\u00a0(8, 4, 2)"));
        assertNull(workGroups("ivec3\u0001(8, 4, 2)"));
        assertNull(workGroups("ivec3(8, 4, 2)\u00a0"));
    }

    @Test
    void refusedFormKeepsEarlierValue() {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 4, 2)"));
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3("));
        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
    }
}
