package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Bounds reading of {@code const vec2}/{@code ivec3}/{@code vec4}
 * constructor directives. The holder used to copy the argument list
 * three times (name strip, trim, parenthesis strip) before splitting
 * it, and the vec4 flatten copied every part again per nested check.
 * These pins feed the same spellings through the real holder: splats,
 * ASCII padding, composed vec4 constructors and hex/octal ivec3
 * components land; malformed, control-padded, wrong-arity and
 * non-finite forms stay refused whole.
 */
class ConstVecConstructorBoundsContractTest {

    private static Vector2f feedVec2(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector2f> seen = new AtomicReference<>();
        holder.acceptConstVec2Directive("someVec", seen::set);
        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.VEC2, "someVec", value));
        return seen.get();
    }

    private static Vector3i feedIvec3(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector3i> seen = new AtomicReference<>();
        holder.acceptConstIVec3Directive("workGroups", seen::set);
        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.IVEC3, "workGroups", value));
        return seen.get();
    }

    private static Vector4f feedVec4(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector4f> seen = new AtomicReference<>();
        holder.acceptConstVec4Directive("colortex0ClearColor", seen::set);
        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.VEC4, "colortex0ClearColor", value));
        return seen.get();
    }

    @Test
    void vec2AndIvec3SpellingsLand() {
        assertEquals(new Vector2f(0.5f, 0.25f), feedVec2("vec2(0.5, 0.25)"));
        assertEquals(new Vector2f(0.5f, 0.5f), feedVec2("vec2(0.5)"));
        assertEquals(new Vector2f(1.0f, 2.0f), feedVec2("vec2 \t( 1 , 2 ) "));
        assertEquals(new Vector3i(8, 8, 12), feedIvec3("ivec3(8, 8, 12)"));
        assertEquals(new Vector3i(8, 8, 8), feedIvec3("ivec3(8)"));
        assertEquals(new Vector3i(8, 8, -3), feedIvec3("ivec3(0x8, 010, -3)"));
    }

    @Test
    void vec4FlatSplatAndComposedLand() {
        assertEquals(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f),
                feedVec4("vec4(0.25, 0.5, 0.75, 1.0)"));
        assertEquals(new Vector4f(0.5f, 0.5f, 0.5f, 0.5f), feedVec4("vec4(0.5)"));
        assertEquals(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f),
                feedVec4("vec4(vec3(0.25, 0.5, 0.75), 1.0)"));
        assertEquals(new Vector4f(0.1f, 0.2f, 0.3f, 0.4f),
                feedVec4("vec4( vec2 ( 0.1 , 0.2 ) , vec2(0.3, 0.4) )"));
        assertEquals(new Vector4f(0.5f, 0.5f, 0.5f, 1.0f),
                feedVec4("vec4(vec3(0.5), 1.0)"));
    }

    @Test
    void malformedFormsStayRefused() {
        assertNull(feedVec2("vec2("));
        assertNull(feedVec2("vec2()"));
        assertNull(feedVec2("vec2(1, 2, 3)"));
        assertNull(feedVec2("vec2(1,)"));
        assertNull(feedVec2("vec2x(1, 2)"));
        assertNull(feedIvec3("ivec3(8, 8)"));
        assertNull(feedIvec3("ivec3(8, 8, 12"));
        assertNull(feedVec4("vec4(vec3(0.0, 0.0, 0.0),)"));
        assertNull(feedVec4("vec4(vec23(0.1, 0.2), 1.0, 1.0)"));
        assertNull(feedVec4("vec4(ivec3(0, 0, 0), 1.0)"));
        assertNull(feedVec4("vec4(vec2(0.1, 0.2), 1.0)"));
        assertNull(feedVec4("vec4(1e999, 0.0, 0.0, 1.0)"));
    }

    @Test
    void controlPaddedComponentsStayRefused() {
        assertNull(feedVec2("vec2(\u00011, 2)"));
        assertNull(feedVec4("vec4(\u00010.5, 0.5, 0.5, 0.5)"));
        assertNull(feedVec4("vec4(vec2(\u00010.1, 0.2), 0.3, 0.4)"));
    }
}
