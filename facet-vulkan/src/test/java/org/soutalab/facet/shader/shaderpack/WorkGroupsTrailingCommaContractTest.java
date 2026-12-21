package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

/**
 * A trailing comma in a compute dispatch constructor names no extra
 * argument: {@code ivec3(2, 2, 2,)} split without a limit discarded
 * the trailing empty segment and landed as the genuine dispatch
 * (and {@code ivec3(4,)} as the splat), silently overwriting an
 * earlier valid declaration, and {@code vec2(0.5, 0.5,)} /
 * {@code vec2(0.5,)} did the same for {@code workGroupsRender}.
 * The empty trailing argument must fail arity log-and-drop, like
 * the trailing-dot {@code variable.}/{@code uniform.} names;
 * canonical, splat and wrong-count forms keep their behaviour.
 */
class WorkGroupsTrailingCommaContractTest {

    private static ComputeSource parseAbsolute(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroups(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.IVEC3, "workGroups", value));
        return source;
    }

    private static ComputeSource parseRelative(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.VEC2, "workGroupsRender", value));
        return source;
    }

    @Test
    void trailingCommaAbsoluteFormsAreRefused() {
        assertNull(parseAbsolute("ivec3(2, 2, 2,)").getWorkGroups());
        assertNull(parseAbsolute("ivec3(4,)").getWorkGroups());
    }

    @Test
    void trailingCommaRelativeFormsAreRefused() {
        assertNull(parseRelative("vec2(0.5, 0.5,)").getWorkGroupRelative());
        assertNull(parseRelative("vec2(0.5,)").getWorkGroupRelative());
    }

    @Test
    void canonicalAndSplatFormsStillParse() {
        assertEquals(new Vector3i(2, 2, 2), parseAbsolute("ivec3(2, 2, 2)").getWorkGroups());
        assertEquals(new Vector3i(4, 4, 4), parseAbsolute("ivec3(4)").getWorkGroups());
        assertEquals(new Vector2f(0.5f, 0.25f), parseRelative("vec2(0.5, 0.25)").getWorkGroupRelative());
        assertEquals(new Vector2f(0.5f, 0.5f), parseRelative("vec2(0.5)").getWorkGroupRelative());
    }

    @Test
    void wrongCountsStillRefuse() {
        assertNull(parseAbsolute("ivec3(2, 2)").getWorkGroups());
        assertNull(parseRelative("vec2(0.5, 0.5, 0.5)").getWorkGroupRelative());
    }
}
