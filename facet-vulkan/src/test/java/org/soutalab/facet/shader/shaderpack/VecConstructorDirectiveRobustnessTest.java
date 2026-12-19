package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Issue #2243: the vec-constructor directive parsers logged a malformed
 * value and then kept parsing it. A wrong argument count escaped as an
 * ArrayIndexOutOfBoundsException out of pack / program loading, and a
 * missing closing parenthesis silently dropped the value's last digit
 * ({@code ivec3(8, 8, 12} read as {@code (8, 8, 1)}). A malformed
 * directive must be dropped, like the int / float branches beside it.
 */
class VecConstructorDirectiveRobustnessTest {

    private static ConstDirectiveParser.ConstDirective directive(ConstDirectiveParser.Type type, String key, String value) {
        return new ConstDirectiveParser.ConstDirective(type, key, value);
    }

    @Test
    void computeWorkGroupsWithTooFewArgumentsIsDropped() {
        ComputeSource source = new ComputeSource("comp", "", null);

        assertDoesNotThrow(() -> ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 8)")));
        assertNull(source.getWorkGroups());
    }

    @Test
    void computeWorkGroupsMissingClosingParenIsDroppedNotMisread() {
        ComputeSource source = new ComputeSource("comp", "", null);

        assertDoesNotThrow(() -> ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 8, 12")));
        assertNull(source.getWorkGroups(), "the unterminated constructor must not be read as (8, 8, 1)");
    }

    @Test
    void computeWorkGroupsRelativeWithTooManyArgumentsIsDropped() {
        ComputeSource source = new ComputeSource("comp", "", null);

        assertDoesNotThrow(() -> ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                directive(ConstDirectiveParser.Type.VEC2, "workGroupsRender", "vec2(0.5, 0.5, 0.5)")));
        assertNull(source.getWorkGroupRelative());
    }

    @Test
    void validComputeWorkGroupsStillParse() {
        ComputeSource source = new ComputeSource("comp", "", null);

        ComputeDirectiveParser.setComputeWorkGroups(source,
                directive(ConstDirectiveParser.Type.IVEC3, "workGroups", "ivec3(8, 8, 12)"));
        assertEquals(new Vector3i(8, 8, 12), source.getWorkGroups());
    }

    @Test
    void holderVec4WithTooFewArgumentsIsDropped() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Object> seen = new AtomicReference<>();
        holder.acceptConstVec4Directive("someClearColor", seen::set);

        // one argument is a splat (see VecSplatConstructorContractTest); two or three are not valid
        assertDoesNotThrow(() -> holder.processDirective(
                directive(ConstDirectiveParser.Type.VEC4, "someClearColor", "vec4(1.0, 0.5)")));
        assertNull(seen.get());
    }

    @Test
    void holderVec2MissingClosingParenIsDropped() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Object> seen = new AtomicReference<>();
        holder.acceptConstVec2Directive("someVec", seen::set);

        assertDoesNotThrow(() -> holder.processDirective(
                directive(ConstDirectiveParser.Type.VEC2, "someVec", "vec2(0.5, 0.25")));
        assertNull(seen.get());
    }

    @Test
    void holderIVec3WithTooManyArgumentsIsDropped() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Object> seen = new AtomicReference<>();
        holder.acceptConstIVec3Directive("someVec", seen::set);

        assertDoesNotThrow(() -> holder.processDirective(
                directive(ConstDirectiveParser.Type.IVEC3, "someVec", "ivec3(1, 2, 3, 4)")));
        assertNull(seen.get());
    }
}
