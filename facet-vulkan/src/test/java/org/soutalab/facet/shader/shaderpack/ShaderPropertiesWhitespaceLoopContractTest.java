package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The twelve whitespace-name refusals in ShaderProperties judged each
 * directive name through a chars().anyMatch/noneMatch stream pipeline
 * on every pack load. containsWhitespace scans the same UTF-16 code
 * units in place with the same Character.isWhitespace ruling, so the
 * refused set - including which Unicode spaces count - is unchanged.
 */
class ShaderPropertiesWhitespaceLoopContractTest {

    private static boolean streamOracle(String value) {
        return value.chars().anyMatch(Character::isWhitespace);
    }

    @Test
    void matchesTheStreamOracleOnFixedNames() {
        for (String name : List.of("", "composite", "world0/composite", "foo bar", "foo\tbar",
                " foo", "foo ", "a\u000Bb", "a\u001Cb", "a\u2003b", "a\u2028b", "a\u2029b",
                "a\u3000b", "colortex0", "foo\uD83D\uDE00bar")) {
            assertEquals(streamOracle(name), ShaderProperties.containsWhitespace(name),
                    "name length " + name.length());
        }
    }

    @Test
    void nonBreakingAndZeroWidthSpacesStayAccepted() {
        // Character.isWhitespace excludes both, and the stream form
        // accepted them; the loop must not widen the refused set.
        assertFalse(ShaderProperties.containsWhitespace("foo\u00A0bar"), "NBSP accepted");
        assertFalse(ShaderProperties.containsWhitespace("foo\u200Bbar"), "ZWSP accepted");
        assertTrue(ShaderProperties.containsWhitespace("foo\u2003bar"), "em space refused");
    }

    @Test
    void matchesTheStreamOracleOnRandomizedNames() {
        Random random = new Random(1822L);
        String alphabet = "abcXYZ019._/ \t\u000B\u00A0\u2003\u200B\u2028";
        for (int trial = 0; trial < 500; trial++) {
            StringBuilder name = new StringBuilder();
            int length = random.nextInt(24);
            for (int i = 0; i < length; i++) {
                name.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            assertEquals(streamOracle(name.toString()),
                    ShaderProperties.containsWhitespace(name.toString()),
                    "trial " + trial);
        }
    }

    @Test
    void whitespacePassNamesStillRefuseAndPlainNamesStillLand(@TempDir Path tempDir) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties properties = new ShaderProperties(
                "scale.foo\\ bar=0.5\nscale.composite=0.25\n",
                new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
        assertEquals(1, properties.getViewportScaleOverrides().size(),
                "only the plain scale name lands");
        assertTrue(properties.getViewportScaleOverrides().containsKey("composite"));
    }
}
