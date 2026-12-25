package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Interface-block member text is normalized for the cross-stage agreement
 * check over patterns compiled once instead of recompiling the comment and
 * whitespace patterns on every block declaration. The agreement form is
 * unchanged: comments and whitespace runs do not make two declarations of
 * the same block disagree, and a real member difference still refuses.
 */
class ModGlslTranslatorBlockMemberPatternContractTest {

    private static final String VERTEX = """
            #version 120
            layout(std140) uniform Shared {
                vec4 tint;
                float gain;
            };
            attribute vec4 pos;
            void main() { gl_Position = pos * gain; }
            """;

    private static String fragment(String members) {
        return "#version 120\n"
                + "layout(std140) uniform Shared {\n" + members + "\n};\n"
                + "void main() { gl_FragColor = tint * gain; }\n";
    }

    @Test
    void commentAndWhitespaceOnlyDifferencesStillAgree() {
        // A block comment spanning lines and carrying member-like text, a
        // line comment doing the same, and tabs/extra spacing: none of it
        // is member text, so the two declarations still agree.
        ModGlslTranslator.Result result = ModGlslTranslator.translateDirect(VERTEX, fragment(
                "\tvec4   tint; /* float extra;\n"
                        + "       vec4 phantom; */\n"
                        + "    float\tgain; // vec4 alsoPhantom;"));
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertEquals(1, result.blocks().size());
        assertEquals("Shared", result.blocks().get(0).name());
    }

    @Test
    void aRealMemberDifferenceStillRefuses() {
        for (String members : new String[] {
                "vec4 tint;\n    float gain;\n    float extra;",
                "vec4 tint;\n    int gain;",
                "vec3 tint;\n    float gain;"}) {
            ModGlslTranslator.Result result =
                    ModGlslTranslator.translateDirect(VERTEX, fragment(members));
            assertNotNull(result.failure(), members);
            assertTrue(result.failure().contains("declared with different members across the stages"),
                    () -> "unexpected failure: " + result.failure());
        }
    }

    @Test
    void repeatedCallsOverSharedPatternsAreIdentical() {
        String agreeing = fragment("vec4 tint; /* note */ float gain;");
        ModGlslTranslator.Result first = ModGlslTranslator.translateDirect(VERTEX, agreeing);
        assertNull(first.failure(), () -> "unexpected failure: " + first.failure());
        for (int i = 0; i < 3; i++) {
            ModGlslTranslator.Result again = ModGlslTranslator.translateDirect(VERTEX, agreeing);
            assertNull(again.failure(), () -> "unexpected failure: " + again.failure());
            assertEquals(first.blocks(), again.blocks());
            assertEquals(first.fragment(), again.fragment());
        }
    }
}
