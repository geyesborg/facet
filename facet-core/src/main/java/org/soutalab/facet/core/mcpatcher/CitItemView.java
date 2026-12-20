package org.soutalab.facet.core.mcpatcher;

import java.util.Map;

/**
 * A live item stack flattened to plain values for CIT matching
 * (q-facet-v041-0045). The forge-side adapter builds this from an
 * {@code ItemStack}; keeping the matcher on plain values means the
 * matching semantics (damage percent conversion, NBT conditions,
 * enchantment conditions) are testable without a running game.
 *
 * <p>{@code nbt} is the stack's tag compound flattened to nested
 * {@code Map<String, Object>} / {@code List<Object>} / String / Number
 * values. {@code enchantments} maps enchantment id to level and
 * {@code enchantmentNames} maps registry name ({@code namespace:path},
 * modded names included) to level, for name conditions whose id is not
 * fixed by the era grammar.</p>
 */
public record CitItemView(
        String itemId,
        int damage,
        int maxDamage,
        int stackSize,
        Map<Integer, Integer> enchantments,
        Map<String, Object> nbt,
        Map<String, Integer> enchantmentNames) {

    public CitItemView {
        enchantments = enchantments == null ? Map.of() : Map.copyOf(enchantments);
        nbt = nbt == null ? Map.of() : Map.copyOf(nbt);
        enchantmentNames = enchantmentNames == null ? Map.of() : Map.copyOf(enchantmentNames);
    }

    /** A view with no registry-name enchantments (id conditions only). */
    public CitItemView(String itemId, int damage, int maxDamage, int stackSize,
            Map<Integer, Integer> enchantments, Map<String, Object> nbt) {
        this(itemId, damage, maxDamage, stackSize, enchantments, nbt, Map.of());
    }

    /**
     * Damage as a percentage of max damage, OptiFine/MCPatcher common
     * form: {@code (100 * damage) / maxDamage} with integer truncation
     * (decomp record D6). An undamageable stack (maxDamage &le; 0)
     * reports 0, so a percent rule can only match it through a range
     * that includes 0.
     */
    public int damagePercent() {
        if (maxDamage <= 0) {
            return 0;
        }
        return (int) (100L * damage / maxDamage);
    }
}
