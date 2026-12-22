package org.soutalab.facet.forge;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLeaves;
import net.minecraft.util.ResourceLocation;

import org.soutalab.facet.shader.shaderpack.IdMap;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

/**
 * Production wiring for {@link IdMap#setExtraLeavesSupplier}: modded leaf
 * blocks join the pack's {@code minecraft:leaves} entry (and the
 * {@code %minecraft:leaves} tag), so they wave with the vanilla leaves
 * instead of resolving to the unmapped material id.
 *
 * <p>The supplier is lazy: it enumerates the block registry when a pack's
 * {@code block.properties} is parsed, not when it is installed. Installing
 * it during mod construction is therefore safe even though no modded block
 * is registered yet at that point, and no cache is kept, so a registry
 * that was still incomplete at an early parse cannot pin an empty result.
 * Enumeration runs once per pack parse, never per frame.
 */
public final class ModdedLeaves {

    private ModdedLeaves() {
    }

    /** Registers the extra-leaves supplier with {@link IdMap}. */
    public static void install() {
        IdMap.setExtraLeavesSupplier(() -> collect(Block.REGISTRY));
    }

    /**
     * The registered leaf blocks outside the {@code minecraft} namespace:
     * {@link BlockLeaves} instances with a registry name. Vanilla leaves
     * are already named by the pack entry itself, a non-leaf block that
     * merely uses the leaves material is not a leaf block, and a block
     * with no registry name cannot be named in a pack entry at all.
     */
    static List<NamespacedId> collect(Iterable<Block> blocks) {
        List<NamespacedId> leaves = new ArrayList<>();
        for (Block block : blocks) {
            if (!(block instanceof BlockLeaves)) {
                continue;
            }
            ResourceLocation name = block.getRegistryName();
            if (name == null || "minecraft".equals(name.getNamespace())) {
                continue;
            }
            leaves.add(new NamespacedId(name.getNamespace(), name.getPath()));
        }
        return leaves;
    }
}
