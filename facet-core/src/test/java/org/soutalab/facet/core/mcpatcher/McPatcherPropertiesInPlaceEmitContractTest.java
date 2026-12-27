package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Single-line entries are emitted straight from the physical line and
 * the key/value bounds are scanned in place, instead of round-tripping
 * every logical line through the continuation builder and copying the
 * trimmed line and both separator sides again. The rulings are the old
 * copying form's exactly: every separator spelling, comments, blank
 * lines, continuations, escaped trailing spaces and duplicate keys
 * land (or refuse) as before.
 */
class McPatcherPropertiesInPlaceEmitContractTest {

    @Test
    void separatorSpellingsLandAsBefore() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=1\nb:2\nc 3\nd = 4\ne : 5\nf\t=\t6\ng\nh=\ni:  \n  j  =  7  \n");

        assertEquals("1", p.get("a"));
        assertEquals("2", p.get("b"));
        assertEquals("3", p.get("c"));
        assertEquals("4", p.get("d"));
        assertEquals("5", p.get("e"));
        assertEquals("6", p.get("f"));
        assertEquals("", p.get("g"));
        assertEquals("", p.get("h"));
        assertEquals("", p.get("i"));
        assertEquals("7", p.get("j"));
    }

    @Test
    void commentsBlanksAndEmptyKeysAreSkipped() {
        McPatcherProperties p = McPatcherProperties.parse(
                "# comment\\\nk=v\n! bang\n   \n\t\n=v\n: w\nreal=1\n");

        assertEquals("v", p.get("k"));
        assertEquals("1", p.get("real"));
        assertEquals(2, p.asMap().size());
    }

    @Test
    void continuationsJoinAndStripLeadingPadding() {
        McPatcherProperties p = McPatcherProperties.parse(
                "k=one\\\n   two\\\n\tthree\neven=one\\\\\nnext=2\nopen=one\\\n   two");

        assertEquals("onetwothree", p.get("k"));
        assertEquals("one\\", p.get("even"));
        assertEquals("2", p.get("next"));
        assertEquals("onetwo", p.get("open"));
    }

    @Test
    void escapedTrailingSpacesAndSeparatorsStay() {
        McPatcherProperties p = McPatcherProperties.parse(
                "name=value\\ \nkey\\ =v\nonly=\\ \nws \\ \nk\\=x=y\nback\\\\=z\n");

        assertEquals("value ", p.get("name"));
        assertEquals("v", p.get("key "));
        assertEquals(" ", p.get("only"));
        assertEquals(" ", p.get("ws"));
        assertEquals("y", p.get("k=x"));
        assertEquals("z", p.get("back\\"));
    }

    @Test
    void bomDuplicatesAndNonAsciiPaddingAreUnchanged() {
        McPatcherProperties p = McPatcherProperties.parse(
                "\uFEFFmethod=ctm\nmethod=repeat\npad\u001C=1\nem\u2003=2\n");

        assertEquals("repeat", p.get("method"));
        assertEquals(List.of("ctm", "repeat"), p.getAll("method"));
        assertEquals("1", p.get("pad\u001C"));
        assertNull(p.get("pad"));
        assertEquals("2", p.get("em\u2003"));
    }
}
