package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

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
}
