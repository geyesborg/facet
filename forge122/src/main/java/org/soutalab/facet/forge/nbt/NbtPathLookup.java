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
        // Scan the dotted segments in place: split("\\.") compiled a
        // regex and allocated the segment array on every lookup. The
        // rulings are the split's exactly - trailing empty segments
        // drop (so "ench.0.id." still lands on the leaf), an all-dots
        // path walks zero segments and answers the root, the empty
        // path is one empty segment, and leading/interior empty
        // segments stay and miss as before. A segment is substringed
        // only for a compound key; a list index parses from its bounds.
        int limit = path.length();
        while (limit > 0 && path.charAt(limit - 1) == '.') {
            limit--;
        }
        if (limit > 0 || path.isEmpty()) {
            int start = 0;
            while (true) {
                int dot = path.indexOf('.', start);
                int end = (dot < 0 || dot >= limit) ? limit : dot;
                if (current == null) {
                    return null;
                }
                if (current instanceof NBTTagCompound compound) {
                    String segment = path.substring(start, end);
                    current = compound.hasKey(segment) ? compound.getTag(segment) : null;
                } else if (current instanceof NBTTagList list) {
                    int index = listIndex(path, start, end);
                    current = (index >= 0 && index < list.tagCount()) ? list.get(index) : null;
                } else {
                    return null;
                }
                if (end == limit) {
                    break;
                }
                start = end + 1;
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
    private static int listIndex(String path, int start, int end) {
        if (start == end) {
            return -1;
        }
        int index = 0;
        for (int i = start; i < end; i++) {
            char c = path.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            int digit = c - '0';
            if (index > (Integer.MAX_VALUE - digit) / 10) {
                return -1;
            }
            index = index * 10 + digit;
        }
        return index;
    }
}
