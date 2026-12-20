package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The tokenizer materialised every token before the 512-node cap could reject during parsing,
 * so a {@code "1+1+1+…"} expression inside the 4 MiB JSON cap allocated millions of token
 * records for a guaranteed rejection. Tokens are now capped while tokenizing, at a generous
 * multiple of the node cap that no in-limits expression can reach.
 */
class CemExprTokenCapContractTest {

    @Test
    void anExpressionOverTheTokenCapIsRefusedWhileTokenizing() {
        String source = "+1".repeat(CemLimits.MAX_EXPR_TOKENS / 2 + 1);
        CemParseException error = assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat(source, name -> null));
        assertTrue(error.getMessage().contains("max token count " + CemLimits.MAX_EXPR_TOKENS),
                error.getMessage());
    }

    @Test
    void anExpressionExactlyAtTheTokenCapStillTokenizes() {
        String source = "+1".repeat(CemLimits.MAX_EXPR_TOKENS / 2);
        // the cap counts real tokens; the trailing EOF marker is not one of them
        assertEquals(CemLimits.MAX_EXPR_TOKENS + 1, CemExprTokenizer.tokenize(source).size());
    }

    @Test
    void aValidExpressionNearTheNodeCapStillParses() {
        // 256 terms + 255 binary operators = 511 nodes, each term wrapped in
        // parentheses and unary pluses so tokens far outnumber nodes
        String term = "((++1))";
        String source = String.join("+", java.util.Collections.nCopies(256, term));
        assertNotNull(CemExprParser.parseFloat(source, name -> null));
    }
}
