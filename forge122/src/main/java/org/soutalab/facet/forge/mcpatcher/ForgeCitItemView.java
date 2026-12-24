package org.soutalab.facet.forge.mcpatcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import org.soutalab.facet.core.mcpatcher.CitItemView;

/**
 * Forge-side CIT adapter (q-facet-v041-0055): flattens a live
 * {@link ItemStack} into the plain-value {@link CitItemView} the pure
 * matcher consumes. NBT is flattened recursively — compounds to maps,
 * lists to lists, strings to strings, numeric tags to {@link Number}s —
 * matching the shape {@code CitMatcher}'s {@code nbt.*} walk expects.
 *
 * <p>The enchantment walk and the NBT flatten are handed over as lazy
 * halves: this runs once per armor layer per entity per frame, and a
 * resolve in which no evaluated rule carries enchantment (or NBT)
 * conditions — or every such rule already failed on item, damage or
 * stack size — never builds that half. When a half is built it is
 * exactly the map the eager form built. The view reads the live stack
 * through its suppliers, so it is for the one resolve that asked for
 * it, never retained across frames.</p>
 */
public final class ForgeCitItemView {

    private ForgeCitItemView() {}

    public static CitItemView of(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new CitItemView("", 0, 0, 0, Map.of(), Map.of(), Map.of());
        }
        var registryName = stack.getItem().getRegistryName();
        String itemId = registryName == null ? "" : registryName.toString();
        return CitItemView.lazy(itemId, stack.getItemDamage(), stack.getMaxDamage(),
                stack.getCount(),
                () -> enchantmentsOf(stack),
                () -> nbtOf(stack));
    }

    private static CitItemView.Enchantments enchantmentsOf(ItemStack stack) {
        Map<Integer, Integer> enchantments = new LinkedHashMap<>();
        Map<String, Integer> enchantmentNames = new LinkedHashMap<>();
        for (Map.Entry<Enchantment, Integer> e : EnchantmentHelper.getEnchantments(stack).entrySet()) {
            int id = Enchantment.REGISTRY.getIDForObject(e.getKey());
            if (id >= 0) {
                enchantments.put(id, e.getValue());
            }
            // Registry names carry modded enchantments, whose ids are not
            // fixed by the era grammar, into the name matcher.
            var name = e.getKey().getRegistryName();
            if (name != null) {
                enchantmentNames.put(name.toString(), e.getValue());
            }
        }
        return new CitItemView.Enchantments(enchantments, enchantmentNames);
    }

    private static Map<String, Object> nbtOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag == null ? Map.of() : flattenCompound(tag);
    }

    static Map<String, Object> flattenCompound(NBTTagCompound compound) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : compound.getKeySet()) {
            out.put(key, flatten(compound.getTag(key)));
        }
        return out;
    }

    static Object flatten(NBTBase tag) {
        if (tag instanceof NBTTagCompound compound) {
            return flattenCompound(compound);
        }
        if (tag instanceof NBTTagList list) {
            List<Object> out = new ArrayList<>(list.tagCount());
            for (int i = 0; i < list.tagCount(); i++) {
                out.add(flatten(list.get(i)));
            }
            return out;
        }
        if (tag instanceof NBTTagString string) {
            return string.getString();
        }
        if (tag instanceof NBTPrimitive primitive) {
            // Keep each tag's own type: string-form comparisons see
            // "3", not "3.0", and raw: matching can tell a byte/short
            // from an int (64b/64s are not 64). Float/double likewise.
            return switch (tag.getId()) {
                case 1 -> (Number) primitive.getByte();
                case 2 -> (Number) primitive.getShort();
                case 3 -> (Number) primitive.getInt();
                case 4 -> (Number) primitive.getLong();
                case 5 -> (Number) primitive.getFloat();
                default -> (Number) primitive.getDouble();
            };
        }
        if (tag instanceof NBTTagByteArray bytes) {
            // Keep the array type: raw:[B;...] is not a list of bytes.
            return bytes.getByteArray().clone();
        }
        if (tag instanceof NBTTagIntArray ints) {
            return ints.getIntArray().clone();
        }
        // Anything unrecognised: string form is the only shape the
        // matcher's value comparison can consume anyway.
        return tag.toString();
    }
}
