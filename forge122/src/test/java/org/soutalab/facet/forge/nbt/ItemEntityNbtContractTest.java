package org.soutalab.facet.forge.nbt;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the NBT half of {@code item.<id>=<name>[nbt.*=...]} /
 * {@code entity.<id>=<name>[...]} consumption: {@link NbtPathLookup} walks dotted paths
 * over the real 1.12.2 tag classes so the facet-vulkan matcher stays Minecraft-free,
 * and the two live seats (held-item id, entity bracket id) hand it the object's actual
 * NBT. Source pins lock the two wirings; path semantics execute on real tags below.
 */
class ItemEntityNbtContractTest {

    private static final String FEEDER =
            "forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java";
    private static final String ENTITY_MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/RenderManagerEntityIdMixin.java";

    private static String source(String repoRelative) throws Exception {
        for (String candidate : new String[] {repoRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return Files.readString(path).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative
                + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void nestedCompoundAndListPathsResolve() {
        NBTTagCompound root = new NBTTagCompound();
        NBTTagCompound display = new NBTTagCompound();
        display.setString("Name", "Excalibur");
        root.setTag("display", display);

        NBTTagList ench = new NBTTagList();
        NBTTagCompound e0 = new NBTTagCompound();
        e0.setShort("id", (short) 16);
        e0.setShort("lvl", (short) 5);
        ench.appendTag(e0);
        root.setTag("ench", ench);

        NbtPathLookup lookup = NbtPathLookup.of(root);
        assertEquals("Excalibur", lookup.get("display.Name"));
        assertEquals("16", lookup.get("ench.0.id"));
        assertEquals("5", lookup.get("ench.0.lvl"));
        assertNull(lookup.get("ench.1.id"));
        assertNull(lookup.get("missing"));
        assertNull(lookup.get("display.Name.deeper"));
        assertNull(lookup.get("ench.foo.id"));
    }

    @Test
    void nullRootAnswersNullForEveryPath() {
        NbtPathLookup lookup = NbtPathLookup.of(null);
        assertNull(lookup.get("ench.0.id"));
    }

    @Test
    void heldItemResolutionHandsTheStackTagToTheSettings() throws Exception {
        String src = source(FEEDER);
        int call = src.indexOf("packSettings.resolveItemId(");
        assertTrue(call > 0, "heldItemId no longer resolves through the pack settings");
        String body = src.substring(call, call + 400);
        assertTrue(body.contains("NbtPathLookup.of(stack.getTagCompound())"),
                "the item's NBT never reaches the pack's nbt-conditional entries");
    }

    @Test
    void entityResolutionFeedsNbtOnlyWhenThePackNeedsIt() throws Exception {
        String src = source(ENTITY_MIXIN);
        assertTrue(src.contains("hasEntityNbtEntries()"),
                "the mixin must gate the NBT read on the pack actually declaring entries");
        assertTrue(src.contains("entity.writeToNBT"),
                "the entity's serialized NBT is the predicate source");
        assertTrue(src.contains("NbtPathLookup.of(facet$entityNbt(entity))"),
                "the entity's NBT never reaches the pack's nbt-conditional entries");
        // The class memo cannot be trusted once ids depend on instance NBT.
        int memoizable = src.indexOf("boolean memoizable = !settings.hasEntityNbtEntries()");
        int memoPut = src.indexOf("facet$idMemoByClass.put(entity.getClass(), resolved)");
        assertTrue(memoizable > 0 && memoPut > memoizable,
                "class memoization must be skipped while nbt-conditional entries exist");
    }
}
