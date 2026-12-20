package org.soutalab.facet.forge.mcpatcher;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import org.soutalab.facet.core.mcpatcher.LegacyNumericIdResolver;

/**
 * Live-registry seat for legacy numeric ids (#2768): a numeric token in an
 * era pack indexed the running game's registry, so the exact resolution is
 * the registry entry that id names in this instance — vanilla ids keep
 * their fixed 1.12.2 assignments, and a modded entry resolves the same way
 * MCPatcher resolved it. An id with no entry resolves to null and the
 * scanner refuses the rule by name.
 */
public final class ForgeLegacyNumericIds implements LegacyNumericIdResolver {

    public static final ForgeLegacyNumericIds INSTANCE = new ForgeLegacyNumericIds();

    private ForgeLegacyNumericIds() {
    }

    @Override
    public String blockName(int id) {
        if (id < 0) {
            return null;
        }
        Block block = Block.getBlockById(id);
        // getBlockById falls back to air for an unknown id; only id 0 is air.
        if (block == Blocks.AIR && id != 0) {
            return null;
        }
        return block == null || block.getRegistryName() == null
                ? null : block.getRegistryName().toString();
    }

    @Override
    public String itemName(int id) {
        if (id < 0) {
            return null;
        }
        Item item = Item.getItemById(id);
        return item == null || item.getRegistryName() == null
                ? null : item.getRegistryName().toString();
    }
}
