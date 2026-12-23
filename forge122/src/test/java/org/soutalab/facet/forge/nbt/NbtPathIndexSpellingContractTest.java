package org.soutalab.facet.forge.nbt;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A list index segment in a pack {@code nbt.*} path is plain ASCII
 * digits: raw {@code Integer.parseInt} also accepted plus/minus-signed
 * and Unicode decimal-digit spellings, so {@code ench.+0.id},
 * {@code ench.-0.id} and an Arabic-Indic/fullwidth index (reachable
 * through a properties unicode escape) landed on the canonical element
 * instead of missing like {@code ench.foo.id} already does. Plain and
 * leading-zero indices keep resolving.
 */
class NbtPathIndexSpellingContractTest {

    private static NbtPathLookup lookup() {
        NBTTagList ench = new NBTTagList();
        NBTTagCompound e0 = new NBTTagCompound();
        e0.setShort("id", (short) 16);
        ench.appendTag(e0);
        NBTTagCompound e1 = new NBTTagCompound();
        e1.setShort("id", (short) 17);
        ench.appendTag(e1);
        NBTTagCompound root = new NBTTagCompound();
        root.setTag("ench", ench);
        return NbtPathLookup.of(root);
    }

    @Test
    void signedAndUnicodeDigitIndicesMiss() {
        NbtPathLookup lookup = lookup();
        assertNull(lookup.get("ench.+0.id"));
        assertNull(lookup.get("ench.+1.id"));
        assertNull(lookup.get("ench.-0.id"));
        assertNull(lookup.get("ench.-1.id"));
        // Arabic-Indic zero/one and fullwidth zero/one.
        assertNull(lookup.get("ench.\u0660.id"));
        assertNull(lookup.get("ench.\u0661.id"));
        assertNull(lookup.get("ench.\uff10.id"));
        assertNull(lookup.get("ench.\uff11.id"));
        assertNull(lookup.get("ench. 0.id"));
        assertNull(lookup.get("ench.2147483648.id"));
    }

    @Test
    void plainIndicesUnchanged() {
        NbtPathLookup lookup = lookup();
        assertEquals("16", lookup.get("ench.0.id"));
        assertEquals("17", lookup.get("ench.1.id"));
        assertEquals("16", lookup.get("ench.00.id"));
        assertEquals("17", lookup.get("ench.01.id"));
        assertNull(lookup.get("ench.2.id"));
        assertNull(lookup.get("ench.foo.id"));
    }
}
