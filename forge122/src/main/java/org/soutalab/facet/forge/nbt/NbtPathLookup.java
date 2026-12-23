package org.soutalab.facet.forge.nbt;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import org.jetbrains.annotations.Nullable;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;

/**
 * Walks a dotted NBT path ({@code "ench.0.id"}) over a 1.12.2 tag tree for the pack's
 * {@code item.<id>=<name>[nbt.*=...]} / {@code entity.<id>=<name>[nbt.*=...]} entries.
 * Numeric leaves answer their raw value with the 1.12 type suffixes ({@code 16b},
 * {@code 16s}, {@code 16L}, {@code 1.0d}) normalized away, so a pack writing
 * {@code nbt.id=16} matches regardless of which numeric tag width the game stored.
 */
public final class NbtPathLookup implements BlockRenderingSettings.NbtAccess {

    @Nullable
    private final NBTBase root;

    private NbtPathLookup(@Nullable NBTBase root) {
        this.root = root;
    }

    public static NbtPathLookup of(@Nullable NBTTagCompound root) {
        return new NbtPathLookup(root);
    }

    @Override
    @Nullable
    public String get(String path) {
        NBTBase current = root;
        for (String segment : path.split("\\.")) {
            if (current == null) {
                return null;
            }
            if (current instanceof NBTTagCompound compound) {
                current = compound.hasKey(segment) ? compound.getTag(segment) : null;
            } else if (current instanceof NBTTagList list) {
                int index = listIndex(segment);
                current = (index >= 0 && index < list.tagCount()) ? list.get(index) : null;
            } else {
                return null;
            }
        }
        if (current == null) {
            return null;
        }
        if (current instanceof NBTTagString string) {
            return string.getString();
        }
        if (current instanceof NBTPrimitive number) {
            double d = number.getDouble();
            long l = number.getLong();
            return d == l ? Long.toString(l) : Double.toString(d);
        }
        return current.toString();
    }

    /**
     * One list index segment: plain ASCII digits, or -1 when garbled.
     * {@link Integer#parseInt} alone would also accept a leading
     * {@code +}/{@code -} (so {@code ench.+0.id} and {@code ench.-0.id}
     * landed on element 0) and Unicode decimal digits (an Arabic-Indic
     * or fullwidth index, reachable through a properties unicode
     * escape, landed as the canonical index), even though the pack
     * path grammar writes plain digits and a garbled segment already
     * misses like {@code ench.foo.id}. Leading zeros stay, mirroring
     * the {@code tiles=}/{@code weights=} plain-digit seats.
     */
    private static int listIndex(String segment) {
        if (segment.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        try {
            return Integer.parseInt(segment);
        } catch (NumberFormatException overflow) {
            return -1;
        }
    }
}
