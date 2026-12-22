package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Composed {@code const vec4} clear-colour constructors. GLSL builds a
 * vec4 from smaller vectors ({@code vec4(vec3(0.0), 1.0)},
 * {@code vec4(0.0, vec3(1.0))}, {@code vec4(vec2(...), vec2(...))}),
 * but the directive holder split the argument list on every comma and
 * then required exactly four scalar parts, so a composed clear colour
 * counted as two or three parts and was dropped, keeping the default
 * clear colour. These pins feed the composed forms through the real
 * holder; wrong component totals, trailing commas, non-float nested
 * constructors, and non-finite components stay refused whole.
 */
class ConstVec4ComposedConstructorContractTest {

    private static Vector4f feed(String value) {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector4f> seen = new AtomicReference<>();
        holder.acceptConstVec4Directive("colortex0ClearColor", seen::set);
        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.VEC4, "colortex0ClearColor", value));
        return seen.get();
    }

    @Test
    void vec3PlusScalarComposes() {
        assertEquals(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f),
                feed("vec4(vec3(0.25, 0.5, 0.75), 1.0)"));
        assertEquals(new Vector4f(0.0f, 0.25f, 0.5f, 0.75f),
                feed("vec4(0.0, vec3(0.25, 0.5, 0.75))"));
    }

    @Test
    void vec2PairsAndMixedScalarsCompose() {
        assertEquals(new Vector4f(0.1f, 0.2f, 0.3f, 0.4f),
                feed("vec4(vec2(0.1, 0.2), vec2(0.3, 0.4))"));
        assertEquals(new Vector4f(0.1f, 0.2f, 0.3f, 1.0f),
                feed("vec4(vec2(0.1, 0.2), 0.3, 1.0)"));
        assertEquals(new Vector4f(0.0f, 0.2f, 0.3f, 1.0f),
                feed("vec4(0.0, vec2(0.2, 0.3), 1.0)"));
    }

    @Test
    void nestedSplatAndVec4CopyCompose() {
        assertEquals(new Vector4f(0.5f, 0.5f, 0.5f, 1.0f),
                feed("vec4(vec3(0.5), 1.0)"));
        assertEquals(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f),
                feed("vec4(vec4(0.25, 0.5, 0.75, 1.0))"));
    }

    @Test
    void flatAndSplatNeighboursUnchanged() {
        assertEquals(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f),
                feed("vec4(0.25, 0.5, 0.75, 1.0)"));
        assertEquals(new Vector4f(0.5f, 0.5f, 0.5f, 0.5f),
                feed("vec4(0.5)"));
    }

    @Test
    void wrongTotalsAndMalformedFormsStayRefused() {
        assertNull(feed("vec4(vec3(0.0), vec3(1.0))"));
        assertNull(feed("vec4(vec2(0.1, 0.2), 1.0)"));
        assertNull(feed("vec4(vec3(0.0, 0.0, 0.0),)"));
        assertNull(feed("vec4(ivec3(0, 0, 0), 1.0)"));
        assertNull(feed("vec4(vec5(0.0), 1.0)"));
        assertNull(feed("vec4(vec3(0.0, 0.0), 1.0)"));
        assertNull(feed("vec4(vec3(0.0, 0.0, 0.0, 0.0), 1.0)"));
    }

    @Test
    void nonFiniteComposedComponentKeepsEarlierValue() {
        DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
        AtomicReference<Vector4f> seen = new AtomicReference<>();
        holder.acceptConstVec4Directive("colortex0ClearColor", seen::set);
        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.VEC4, "colortex0ClearColor",
                "vec4(0.25, 0.5, 0.75, 1.0)"));
        holder.processDirective(new ConstDirectiveParser.ConstDirective(
                ConstDirectiveParser.Type.VEC4, "colortex0ClearColor",
                "vec4(vec3(NaN, 0.0, 0.0), 1.0)"));
        assertEquals(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f), seen.get());
    }
}
