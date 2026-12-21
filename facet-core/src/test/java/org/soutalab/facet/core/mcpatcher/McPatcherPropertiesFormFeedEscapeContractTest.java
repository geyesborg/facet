package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * {@code \f} is one of the standard .properties escape spellings
 * (form feed, U+000C), alongside {@code \n}, {@code \t} and
 * {@code \r}. It used to fall through to the default branch, losing
 * the backslash and leaving a literal {@code f} in the key or value.
 */
class McPatcherPropertiesFormFeedEscapeContractTest {

    @Test
    void aFormFeedEscapeInAValueDecodes() {
        McPatcherProperties p = McPatcherProperties.parse("a=x\\fy\n");

        assertEquals("x\fy", p.get("a"));
    }

    @Test
    void aFormFeedEscapeInAKeyDecodes() {
        McPatcherProperties p = McPatcherProperties.parse("k\\fey=1\n");

        assertEquals("1", p.get("k\fey"));
        assertNull(p.get("kfey"));
    }

    @Test
    void neighbouringEscapesAreUnchanged() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=x\\ny\nb=x\\ty\nc=x\\ry\nd=x\\\\y\ne=x\\qy\n");

        assertEquals("x\ny", p.get("a"));
        assertEquals("x\ty", p.get("b"));
        assertEquals("x\ry", p.get("c"));
        assertEquals("x\\y", p.get("d"));
        assertEquals("xqy", p.get("e"));
    }
}
