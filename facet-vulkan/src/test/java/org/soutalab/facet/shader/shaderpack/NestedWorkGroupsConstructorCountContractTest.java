package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A nested workGroups constructor must flatten to its own
 * component count. ComputeDirectiveParser only checked the outer
 * total, so ivec3(ivec2(8, 4, 2)) - three scalars in an ivec2 -
 * and ivec3(ivec3(8, 4), 2) - two scalars in an ivec3 - landed on
 * three flattened components and were stored as a genuine
 * dispatch, even though neither nested constructor is one GLSL
 * accepts. These pins run the shapes through the real parser;
 * the valid composed, flat and splat forms land unchanged, and a
 * refused form keeps the earlier value.
 */
class NestedWorkGroupsConstructorCountContractTest {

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
    void nestedConstructorWithWrongComponentCountRefusesWhole() {
        assertNull(workGroups("ivec3(ivec2(8, 4, 2))"));
        assertNull(workGroups("ivec3(ivec3(8, 4), 2)"));
        assertNull(workGroups("ivec3(2, ivec3(8, 4))"));
        assertNull(workGroups("ivec3(ivec2(ivec3(8, 4, 2)))"));
    }

    @Test
    void validComposedFlatAndSplatFormsUnchanged() {
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(ivec2(8, 4), 2)"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, ivec2(4, 2))"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(ivec3(8, 4, 2))"));
        assertEquals(new Vector3i(8, 8, 2), workGroups("ivec3(ivec2(8), 2)"));
        assertEquals(new Vector3i(8, 4, 2), workGroups("ivec3(8, 4, 2)"));
        assertEquals(new Vector3i(4, 4, 4), workGroups("ivec3(4)"));
        assertEquals(new Vector2f(0.5f, 0.25f), workGroupsRender("vec2(vec2(0.5, 0.25))"));
        assertEquals(new Vector2f(0.5f, 0.5f), workGroupsRender("vec2(0.5)"));
    }

    @Test
    void refusedNestedFormKeepsEarlierValue() {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 4, 2)"));
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(ivec2(9, 9, 9))"));
        assertEquals(new Vector3i(8, 4, 2), source.getWorkGroups());
    }
}
