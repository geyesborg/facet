package org.soutalab.facet.core.mcpatcher;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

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
 *
 * <p>The enchantment and NBT halves may be supplied lazily
 * ({@link #lazy}): each half is built on its first accessor call and
 * then held for the rest of this view's life. {@link CitMatcher}
 * short-circuits on item, damage and stack size before either half,
 * and a rule with no enchantment (or no NBT) conditions never touches
 * that half, so a resolve in which no evaluated rule needs a half
 * never builds it. A lazy view is a single-resolve snapshot seat, not
 * a retained cache: its suppliers read the live stack, so it must not
 * be kept across frames or stack changes.</p>
 */
public final class CitItemView {

    /** The enchantment half: id-to-level and registry-name-to-level, built in one walk. */
    public record Enchantments(Map<Integer, Integer> ids, Map<String, Integer> names) {

        public Enchantments {
            ids = ids == null ? Map.of() : Map.copyOf(ids);
            names = names == null ? Map.of() : Map.copyOf(names);
        }
    }

    private final String itemId;
    private final int damage;
    private final int maxDamage;
    private final int stackSize;
    private final Supplier<Enchantments> enchantmentSupplier;
    private final Supplier<Map<String, Object>> nbtSupplier;
    private Enchantments enchantments;
    private Map<String, Object> nbt;

    public CitItemView(String itemId, int damage, int maxDamage, int stackSize,
            Map<Integer, Integer> enchantments, Map<String, Object> nbt,
            Map<String, Integer> enchantmentNames) {
        this.itemId = itemId;
        this.damage = damage;
        this.maxDamage = maxDamage;
        this.stackSize = stackSize;
        this.enchantmentSupplier = null;
        this.nbtSupplier = null;
        this.enchantments = new Enchantments(enchantments, enchantmentNames);
        this.nbt = nbt == null ? Map.of() : Map.copyOf(nbt);
    }

    /** A view with no registry-name enchantments (id conditions only). */
    public CitItemView(String itemId, int damage, int maxDamage, int stackSize,
            Map<Integer, Integer> enchantments, Map<String, Object> nbt) {
        this(itemId, damage, maxDamage, stackSize, enchantments, nbt, Map.of());
    }

    private CitItemView(String itemId, int damage, int maxDamage, int stackSize,
            Supplier<Enchantments> enchantmentSupplier,
            Supplier<Map<String, Object>> nbtSupplier) {
        this.itemId = itemId;
        this.damage = damage;
        this.maxDamage = maxDamage;
        this.stackSize = stackSize;
        this.enchantmentSupplier = enchantmentSupplier;
        this.nbtSupplier = nbtSupplier;
    }

    /**
     * A view whose enchantment and NBT halves are built by the given
     * suppliers on first use. A null supplier (or a supplier returning
     * null) reads as the empty half, like a null map in the eager
     * constructors. Suppliers run at most once per half.
     */
    public static CitItemView lazy(String itemId, int damage, int maxDamage, int stackSize,
            Supplier<Enchantments> enchantments, Supplier<Map<String, Object>> nbt) {
        return new CitItemView(itemId, damage, maxDamage, stackSize, enchantments, nbt);
    }

    public String itemId() {
        return itemId;
    }

    public int damage() {
        return damage;
    }

    public int maxDamage() {
        return maxDamage;
    }

    public int stackSize() {
        return stackSize;
    }

    public Map<Integer, Integer> enchantments() {
        return enchantmentHalf().ids();
    }

    public Map<String, Integer> enchantmentNames() {
        return enchantmentHalf().names();
    }

    public Map<String, Object> nbt() {
        Map<String, Object> built = nbt;
        if (built == null) {
            Map<String, Object> supplied = nbtSupplier == null ? null : nbtSupplier.get();
            built = supplied == null ? Map.of() : Map.copyOf(supplied);
            nbt = built;
        }
        return built;
    }

    private Enchantments enchantmentHalf() {
        Enchantments built = enchantments;
        if (built == null) {
            Enchantments supplied =
                    enchantmentSupplier == null ? null : enchantmentSupplier.get();
            built = supplied == null ? new Enchantments(null, null) : supplied;
            enchantments = built;
        }
        return built;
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

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof CitItemView that)) {
            return false;
        }
        return damage == that.damage
                && maxDamage == that.maxDamage
                && stackSize == that.stackSize
                && Objects.equals(itemId, that.itemId)
                && enchantments().equals(that.enchantments())
                && nbt().equals(that.nbt())
                && enchantmentNames().equals(that.enchantmentNames());
    }

    @Override
    public int hashCode() {
        return Objects.hash(itemId, damage, maxDamage, stackSize,
                enchantments(), nbt(), enchantmentNames());
    }

    @Override
    public String toString() {
        return "CitItemView[itemId=" + itemId
                + ", damage=" + damage
                + ", maxDamage=" + maxDamage
                + ", stackSize=" + stackSize
                + ", enchantments=" + enchantments()
                + ", nbt=" + nbt()
                + ", enchantmentNames=" + enchantmentNames() + "]";
    }
}
