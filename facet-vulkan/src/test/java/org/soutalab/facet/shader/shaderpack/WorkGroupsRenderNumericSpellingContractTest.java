package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.joml.Vector2f;
import org.junit.jupiter.api.Test;

/**
 * {@code workGroupsRender} components are GLSL float literals, like
 * the {@code workGroups} ivec3 sibling parses through
 * {@code parseGlslInt}. Bare {@link Float#parseFloat} also accepts
 * Java-only spellings - an {@code f}/{@code d} suffix
 * ({@code vec2(0.5f, 0.25)}) and hex floats
 * ({@code vec2(0x1.0p-1, 0.25)}) - landing each as the canonical
 * relative dispatch instead of refusing log-and-drop like other
 * garbled directives. Plain GLSL forms keep working, including the
 * integer form a constructor converts ({@code vec2(1)}).
 */
class WorkGroupsRenderNumericSpellingContractTest {

    private static Vector2f parse(String value) {
        ComputeSource source = new ComputeSource("comp", "", null);
        ComputeDirectiveParser.setComputeWorkGroupsRelative(source,
                new ConstDirectiveParser.ConstDirective(
                        ConstDirectiveParser.Type.VEC2, "workGroupsRender", value));
        return source.getWorkGroupRelative();
    }

    @Test
    void javaSuffixSpellingsAreRefused() {
        assertNull(parse("vec2(0.5f, 0.25)"));
        assertNull(parse("vec2(0.5, 0.25d)"));
        assertNull(parse("vec2(0.5F)"));
    }

    @Test
    void hexFloatSpellingsAreRefused() {
        assertNull(parse("vec2(0x1.0p-1, 0.25)"));
        assertNull(parse("vec2(0.5, 0x1.0p-2)"));
    }

    @Test
    void plainGlslFormsStillParse() {
        assertEquals(new Vector2f(0.5f, 0.25f), parse("vec2(0.5, 0.25)"));
        assertEquals(new Vector2f(0.5f, 0.25f), parse("vec2(.5, 25e-2)"));
        assertEquals(new Vector2f(2.0f, 0.5f), parse("vec2(2., +0.5)"));
        assertEquals(new Vector2f(1.0f, 1.0f), parse("vec2(1)"));
    }
}
