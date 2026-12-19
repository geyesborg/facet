package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BH20-C4: a failing directive in a .properties source must fail the load
 * loudly. {@code PropertiesPreprocessor.process} used to catch every
 * exception from the token loop, log it, and return the partial output
 * accumulated so far - one bad line silently dropped every directive after
 * it and the pack half-loaded. The GLSL side (JcppProcessor) rethrows;
 * this pins properties to the same contract. jcpp 1.4.14 also reports
 * directive failures to the listener instead of throwing (its default
 * listener only counts them), so the fix checks the listener's error
 * count after the loop as well.
 */
class PropertiesPreprocessorContractTest {

    @Test
    void failingDirectiveRaisesInsteadOfReturningATruncatedResult() {
        String source = """
                foo=bar
                #error facet contract probe failure
                baz=quux
                """;
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> PropertiesPreprocessor.preprocessSource(source, List.<StringPair>of()));
        assertTrue(thrown.getMessage().contains("Properties pre-processing failed"), thrown.getMessage());
    }

    @Test
    void wellFormedSourceStillPreprocesses() {
        String source = """
                foo=bar
                baz=quux
                """;
        String result = PropertiesPreprocessor.preprocessSource(source, List.<StringPair>of());
        assertTrue(result.contains("foo=bar"), result);
        assertTrue(result.contains("baz=quux"), result);
    }

    @Test
    void hashCommentLinesAreNotDirectiveFailures() {
        // In .properties files '#' also marks comments; unknown-directive
        // lines are suppressed by PropertyCollectingListener and must not
        // trip the failure contract.
        String source = """
                # just a comment
                foo=bar
                """;
        String result = PropertiesPreprocessor.preprocessSource(source, List.<StringPair>of());
        assertTrue(result.contains("foo=bar"), result);
    }

    @Test
    void midLineHashSurvivesInsteadOfBeingDeleted() {
        // '#' only starts a comment at line start in .properties files.
        // cleanLine used to delete every mid-line '#', silently rewriting
        // textures/lut#2.png to textures/lut2.png before jcpp ever saw it.
        String source = """
                # just a comment
                customTexture.lut=textures/lut#2.png
                texture.composite.foo=textures/color#1.png
                color=#aabbcc
                label=a#b##c
                windowsPath=textures\\lut#2.png
                foo=bar
                """;
        String result = PropertiesPreprocessor.preprocessSource(source, List.<StringPair>of());
        String compact = result.replaceAll("\\s+", "");
        assertTrue(compact.contains("customTexture.lut=textures/lut#2.png"), result);
        assertTrue(compact.contains("texture.composite.foo=textures/color#1.png"), result);
        assertTrue(compact.contains("color=#aabbcc"), result);
        assertTrue(compact.contains("label=a#b##c"), result);
        assertTrue(compact.contains("windowsPath=textures\\lut#2.png"), result);
        assertTrue(compact.contains("foo=bar"), result);
        assertFalse(compact.contains("textures/lut2.png"), result);
        assertFalse(compact.contains("justacomment"), result);
        assertFalse(result.contains("IRIS_PASSTHROUGHHASH"), result);
        assertFalse(result.contains("IRIS_PASSTHROUGHBACKSLASH"), result);
    }

    @Test
    void passthroughMarkersInAuthoredSourceAreRejected() {
        // The markers are swapped in before jcpp and restored after, so an
        // authored occurrence would be rewritten on the way out; both
        // overloads refuse them up front.
        assertThrows(RuntimeException.class, () -> PropertiesPreprocessor.preprocessSource(
                "foo=IRIS_PASSTHROUGHHASHbar\n", List.<StringPair>of()));
        assertThrows(RuntimeException.class, () -> PropertiesPreprocessor.preprocessSource(
                "foo=IRIS_PASSTHROUGHBACKSLASHbar\n", List.<StringPair>of()));
    }
}
