package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code splitBaseEntry} routed the segment after the first colon to
 * metadata on its first character alone ({@code Character.isDigit}),
 * so a digit-leading modded path such as {@code mymod:2cool_block}
 * was read as metadata for {@code minecraft:mymod} and the whole
 * entry refused, with or without a following meta/state segment. A
 * segment is metadata only when spelled like metadata now (plain
 * ASCII digits, or a comma list opening with a digit); plain meta,
 * meta lists and garbled meta after a full id refuse exactly as
 * before.
 */
class PropertiesTokenizerDigitLeadingPathContractTest {

    @Test
    void digitLeadingPathIsANameNotMetadata() {
        var parsed = PropertiesTokenizer.parseBlockIdentifier("mymod:2cool_block");
        assertEquals("mymod", parsed.id().getNamespace());
        assertEquals("2cool_block", parsed.id().getName());
        assertEquals(Set.of(), parsed.metas());
    }

    @Test
    void digitLeadingPathKeepsFollowingMetaAndState() {
        var withMeta = PropertiesTokenizer.parseBlockIdentifier("mymod:2cool_block:0");
        assertEquals("mymod", withMeta.id().getNamespace());
        assertEquals("2cool_block", withMeta.id().getName());
        assertEquals(Set.of(0), withMeta.metas());

        var withState = PropertiesTokenizer.parseBlockIdentifier(
                "mymod:2cool_block:facing=north");
        assertEquals("2cool_block", withState.id().getName());
        assertEquals(Map.of("facing", "north"), withState.stateProperties());
    }

    @Test
    void plainMetaFormsUnchanged() {
        assertEquals(Set.of(0),
                PropertiesTokenizer.parseBlockIdentifier("stone:0").metas());
        assertEquals(Set.of(0, 2),
                PropertiesTokenizer.parseBlockIdentifier("stone:0,2").metas());
        assertEquals(Set.of(2, -1),
                PropertiesTokenizer.parseBlockIdentifier("stone:2,-1").metas());
        var full = PropertiesTokenizer.parseBlockIdentifier("minecraft:stone:0");
        assertEquals("minecraft", full.id().getNamespace());
        assertEquals("stone", full.id().getName());
        assertEquals(Set.of(0), full.metas());
        assertEquals(Map.of("facing", "north"),
                PropertiesTokenizer.parseBlockIdentifier("stone:facing=north")
                        .stateProperties());
    }

    @Test
    void garbledMetaStillRefuses() {
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("minecraft:stone:+1"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("minecraft:stone:garbage"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:2,"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:2,-0"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:9999999999"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("mymod:2cool:garbage"));
    }
}
