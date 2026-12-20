package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for {@code item.<id>=<name>[nbt.*=...]} / {@code entity.<id>=<name>[...]}
 * entries: they parsed into {@code itemNbtEntries}/{@code entityNbtEntries} but the
 * getters had no caller, so a stick carrying {@code ench.0.id=16} resolved exactly like
 * a plain stick. The built settings now check the conditional entries first - OptiFine's
 * specific-over-plain rule - falling back to the plain map when no predicate set
 * matches, and refusing when the caller supplies no NBT.
 */
class IdMapNbtEntriesContractTest {

    private static ShaderPackOptions emptyOptions(Path root) {
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of()), Map.of());
    }

    private static IdMap load(Path tempDir) {
        return new IdMap(tempDir, emptyOptions(tempDir),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static BlockRenderingSettings.NbtAccess access(Map<String, String> values) {
        return values::get;
    }

    @Test
    void nbtConditionalItemWinsOverPlainMapping(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:stick[nbt.ench.0.id=16]
                item.7=minecraft:stick
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);
        NamespacedId stick = new NamespacedId("minecraft", "stick");

        assertEquals(5, settings.resolveItemId(stick, access(Map.of("ench.0.id", "16"))));
        assertEquals(7, settings.resolveItemId(stick, access(Map.of("ench.0.id", "17"))));
        assertEquals(7, settings.resolveItemId(stick));
        assertTrue(settings.hasItemNbtEntries());
    }

    @Test
    void quotedGlobAndNegationPredicates(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:stick[nbt.display.Name='Excal*']
                item.8=minecraft:stick[nbt.display.Name=!*cursed*]
                item.9=minecraft:stick
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);
        NamespacedId stick = new NamespacedId("minecraft", "stick");

        assertEquals(5, settings.resolveItemId(stick,
                access(Map.of("display.Name", "Excalibur"))));
        assertEquals(8, settings.resolveItemId(stick,
                access(Map.of("display.Name", "plain stick"))));
        assertEquals(9, settings.resolveItemId(stick,
                access(Map.of("display.Name", "a cursed stick"))));
        assertEquals(9, settings.resolveItemId(stick, access(Map.of())));
    }

    @Test
    void entityNbtPredicatesGateTheEntityId(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.3=minecraft:zombie[nbt.CustomName='Herald']
                entity.4=minecraft:zombie
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);
        NamespacedId zombie = new NamespacedId("minecraft", "zombie");

        assertEquals(3, settings.resolveEntityId(zombie,
                access(Map.of("CustomName", "Herald"))));
        assertEquals(4, settings.resolveEntityId(zombie,
                access(Map.of("CustomName", "Villager Guard"))));
        assertEquals(4, settings.resolveEntityId(zombie));
        assertTrue(settings.hasEntityNbtEntries());
    }

    @Test
    void bareKeyIsAnExistenceCheck(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:stick[nbt.ench]
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);
        NamespacedId stick = new NamespacedId("minecraft", "stick");

        assertEquals(5, settings.resolveItemId(stick, access(Map.of("ench", "{id:16}"))));
        assertEquals(-1, settings.resolveItemId(stick, access(Map.of())));
        assertEquals(-1, settings.resolveItemId(stick));
    }

    @Test
    void noNbtAccessKeepsPlainResolution(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:stick[nbt.ench.0.id=16]
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);
        NamespacedId stick = new NamespacedId("minecraft", "stick");

        // The conditional id must not leak into a lookup that cannot evaluate it.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveItemId(stick));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveEntityId(stick));
    }
}
