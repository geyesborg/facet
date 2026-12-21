package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;

import org.junit.jupiter.api.Test;

/**
 * A CIT {@code a}/{@code a-b}/{@code a-} end is plain digits (a leading
 * {@code -} only before a non-zero value): a plus-signed end or signed
 * zero is garbled and refuses the rule like any other unparseable
 * token, instead of landing as the plain form through
 * {@link Integer#parseInt}.
 */
class CitPlusSignedRangeContractTest {

    private static String refusal(String key, String value) throws IOException {
        return CitRule.refusal(McPatcherProperties.parse(
                "type=armor\nitems=diamond_chestplate\ntexture=foo\n"
                        + key + "=" + value + "\n"));
    }

    @Test
    void plusSignedSingleAndOpenEndsRefuse() throws IOException {
        assertNotNull(refusal("damage", "+5"));
        assertNotNull(refusal("damage", "+5-"));
        assertNotNull(refusal("stackSize", "+1"));
        assertNotNull(refusal("enchantmentLevels", "+2"));
        assertNotNull(refusal("enchantmentIDs", "+33"));
    }

    @Test
    void plusSignedRangeEndsRefuse() throws IOException {
        assertNotNull(refusal("damage", "+1-5"));
        assertNotNull(refusal("damage", "1-+5"));
        assertNotNull(refusal("stackSize", "+1-+3"));
        assertNotNull(refusal("damage", "0-5 +10-20"),
                "one garbled token refuses the whole rule");
    }

    @Test
    void signedZeroRefuses() throws IOException {
        assertNotNull(refusal("damage", "-0"));
        assertNotNull(refusal("damage", "-00-5"));
        assertNotNull(refusal("damage", "0--0"));
    }

    @Test
    void plainRangeAndOpenFormsUnchanged() throws IOException {
        assertNull(refusal("damage", "5"));
        assertNull(refusal("damage", "0-50"));
        assertNull(refusal("damage", "5-"));
        assertNull(refusal("damage", "0"));
        assertNull(refusal("damage", "0-50%"));
        assertNull(refusal("stackSize", "1-3"));
        assertNull(refusal("enchantmentLevels", "2-5"));
        assertNull(refusal("enchantmentIDs", "33"));
    }
}
