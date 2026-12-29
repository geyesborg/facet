package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Interface-block member text is normalized for the cross-stage agreement
 * check by an in-place scan instead of three regex passes. The agreement
 * form is unchanged: block comments drop first (earliest close wins, an
 * unclosed opener stays as member text), then line comments and ASCII
 * whitespace runs collapse, so comment/whitespace-only differences agree
 * and a real member difference still refuses.
 */
class ModGlslTranslatorBlockMemberNormalizeScanContractTest {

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

    private static void assertAgrees(String members) {
        ModGlslTranslator.Result result = ModGlslTranslator.translateDirect(VERTEX, fragment(members));
        assertNull(result.failure(), () -> members + " -> " + result.failure());
        assertEquals(1, result.blocks().size());
        assertEquals("Shared", result.blocks().get(0).name());
    }

    private static void assertRefuses(String members) {
        ModGlslTranslator.Result result = ModGlslTranslator.translateDirect(VERTEX, fragment(members));
        assertNotNull(result.failure(), members);
        assertTrue(result.failure().contains("declared with different members across the stages"),
                () -> members + " -> " + result.failure());
    }

    @Test
    void blockAndLineCommentsAndWhitespaceOnlyDifferencesAgree() {
        assertAgrees("\tvec4   tint; /* float extra;\n"
                + "       vec4 phantom; */\n"
                + "    float\tgain; // vec4 alsoPhantom;");
        // Adjacent comments collapse to the single separating space.
        assertAgrees("vec4/* note */tint; float/* note */gain;");
        assertAgrees("vec4 tint;// note\nfloat gain;");
        // A block comment that starts inside a line comment and closes on
        // a later line drops first, joining the line comment across the
        // newline it spanned: the member after its close is line-comment
        // text, so the stages disagree. That ordering is the regex
        // passes' and the scan keeps it.
        assertRefuses("vec4 tint; // /* phantom\n"
                + "       still phantom */ float gain;");
        // Vertical tab, form feed and carriage return are whitespace too.
        assertAgrees("vec4\u000btint;\ffloat\rgain;");
    }

    @Test
    void unclosedBlockCommentRefuses() {
        // No closing */ anywhere after the opener: the block extraction
        // refuses the declaration (the comment swallows its closing
        // brace) before normalization runs, exactly as before.
        for (String members : new String[] {
                "vec4 tint; float gain; /* float extra;",
                "vec4 tint; /* float gain;"}) {
            ModGlslTranslator.Result result =
                    ModGlslTranslator.translateDirect(VERTEX, fragment(members));
            assertNotNull(result.failure(), members);
        }
    }

    @Test
    void earliestCloseEndsABlockComment() {
        // The first */ closes the comment; what follows is member text.
        assertRefuses("vec4 tint; /* note */ float extra; /* note */ float gain;");
        assertAgrees("vec4 tint; /* /* note */ float gain;");
    }

    @Test
    void aRealMemberDifferenceStillRefuses() {
        assertRefuses("vec4 tint;\n    float gain;\n    float extra;");
        assertRefuses("vec4 tint;\n    int gain;");
        // A slash that starts no comment is member text.
        assertRefuses("vec4 tint; float gain; float ratio/a;");
    }
}
