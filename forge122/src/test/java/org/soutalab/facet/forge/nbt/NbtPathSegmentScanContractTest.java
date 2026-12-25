package org.soutalab.facet.forge.nbt;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The dotted path is scanned in place instead of split on a compiled
 * regex per lookup, with the split's rulings kept exactly: trailing
 * empty segments drop, an all-dots path walks zero segments and
 * answers the root, the empty path is one empty segment, and
 * leading/interior empty segments stay. Plain, leading-zero and
 * overflowing list indices rule as before.
 */
class NbtPathSegmentScanContractTest {

    private static NBTTagCompound root() {
        NBTTagList ench = new NBTTagList();
        NBTTagCompound e0 = new NBTTagCompound();
        e0.setShort("id", (short) 16);
        ench.appendTag(e0);
        NBTTagCompound emptyKey = new NBTTagCompound();
        emptyKey.setInteger("x", 5);
        NBTTagCompound root = new NBTTagCompound();
        root.setTag("ench", ench);
        root.setTag("", emptyKey);
        root.setString("name", "facet");
        return root;
    }

    @Test
    void plainAndTrailingDotPathsUnchanged() {
        NbtPathLookup lookup = NbtPathLookup.of(root());
        assertEquals("16", lookup.get("ench.0.id"));
        assertEquals("16", lookup.get("ench.00.id"));
        assertEquals("16", lookup.get("ench.0.id."));
        assertEquals("16", lookup.get("ench.0.id..."));
        assertEquals("facet", lookup.get("name."));
        assertEquals(lookup.get("ench"), lookup.get("ench."));
        assertNull(lookup.get("ench.1.id"));
        assertNull(lookup.get("ench.2147483648.id"));
        assertNull(lookup.get("ench.99999999999999999999.id"));
        assertNull(lookup.get("missing."));
        assertNull(lookup.get("name.x"));
        assertNull(lookup.get("name..x"));
    }

    @Test
    void emptyAndAllDotsPathsKeepSplitRulings() {
        NBTTagCompound root = root();
        NbtPathLookup lookup = NbtPathLookup.of(root);
        // Zero segments: the root itself answers.
        assertEquals(root.toString(), lookup.get("."));
        assertEquals(root.toString(), lookup.get(".."));
        assertEquals(root.toString(), lookup.get("..."));
        // One empty segment: the empty key answers.
        assertEquals(root.getTag("").toString(), lookup.get(""));
        assertEquals("5", lookup.get(".x"));
        assertEquals("5", lookup.get(".x."));
        // Interior empty segments stay and miss.
        assertNull(lookup.get("ench..id"));
        assertNull(lookup.get("..x"));
        assertNull(lookup.get("ench..0.id"));
    }

    @Test
    void nullRootUnchanged() {
        NbtPathLookup lookup = NbtPathLookup.of(null);
        assertNull(lookup.get("ench.0.id"));
        assertNull(lookup.get(""));
        assertNull(lookup.get("."));
    }
}
