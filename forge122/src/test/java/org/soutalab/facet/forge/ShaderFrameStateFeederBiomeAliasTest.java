package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The BIOME_* modern-name aliases: packs written for 1.13+/Iris spell the
 * post-flattening registry paths ({@code snowy_plains}, {@code badlands},
 * {@code nether_wastes}...), but 1.12.2's registry only supplies the legacy
 * names ({@code ice_plains}, {@code mesa}, {@code hell}), so a custom uniform
 * comparing {@code biome == BIOME_SNOWY_PLAINS} referenced a constant that was
 * never registered and the uniform dropped. {@code applyBiomeAliases} now
 * resolves each modern spelling through the 1.12.2 name of the same biome -
 * or registers a never-match sentinel for modern biomes with no 1.12.2
 * equivalent - so the uniform keeps evaluating with the right semantics.
 *
 * The pure applicator executes here directly against a fake registry;
 * {@link #feedSeatAppliesAliasesOverTheRegistryMap} pins the source seat
 * inside {@code fillBiomeDefineIds}, which cannot execute without a live
 * Minecraft registry.
 */
class ShaderFrameStateFeederBiomeAliasTest {

    /** A fake registry: the paths the real 1.12.2 registry supplies. */
    private static Map<String, Integer> fakeLegacyRegistry() {
        Map<String, Integer> ids = new HashMap<>();
        ids.put("minecraft:ice_plains", 12);
        ids.put("minecraft:roofed_forest", 29);
        ids.put("minecraft:mesa", 37);
        ids.put("minecraft:hell", 8);
        ids.put("minecraft:sky", 9);
        ids.put("minecraft:ocean", 0);
        ids.put("minecraft:mutated_ice_flats", 140);
        return ids;
    }

    @Test
    void modernSpellingAliasesTheLegacyBiome() {
        Map<String, Integer> defines = new HashMap<>();
        ShaderFrameStateFeeder.applyBiomeAliases(defines, fakeLegacyRegistry());
        assertEquals(12, defines.get("BIOME_SNOWY_PLAINS"));
        assertEquals(29, defines.get("BIOME_DARK_FOREST"));
        assertEquals(37, defines.get("BIOME_BADLANDS"));
        assertEquals(8, defines.get("BIOME_NETHER_WASTES"));
        assertEquals(9, defines.get("BIOME_END_HIGHLANDS"));
        assertEquals(140, defines.get("BIOME_ICE_SPIKES"));
    }

    @Test
    void intermediateThirteenEraSpellingsAliasToo() {
        Map<String, Integer> defines = new HashMap<>();
        Map<String, Integer> ids = new HashMap<>();
        ids.put("minecraft:mutated_savanna", 163);
        ids.put("minecraft:extreme_hills_plus", 34);
        ids.put("minecraft:ice_plains", 12);
        ids.put("minecraft:extreme_hills", 3);
        ids.put("minecraft:mutated_extreme_hills_plus", 162);
        ids.put("minecraft:stone_beach", 25);
        ids.put("minecraft:deep_ocean", 24);
        ShaderFrameStateFeeder.applyBiomeAliases(defines, ids);
        assertEquals(163, defines.get("BIOME_SHATTERED_SAVANNA"));
        assertEquals(34, defines.get("BIOME_WOODED_MOUNTAINS"));
        // The 1.13-1.17 intermediate spellings whose 1.18 successors
        // (snowy_plains, windswept_hills, stony_shore) already alias:
        // a pack from that era comparing biome == BIOME_SNOWY_TUNDRA
        // found no constant and the uniform dropped.
        assertEquals(12, defines.get("BIOME_SNOWY_TUNDRA"));
        assertEquals(3, defines.get("BIOME_MOUNTAINS"));
        assertEquals(162, defines.get("BIOME_MODIFIED_GRAVELLY_MOUNTAINS"));
        assertEquals(25, defines.get("BIOME_STONE_SHORE"));
        assertEquals(24, defines.get("BIOME_DEEP_WARM_OCEAN"));
    }

    @Test
    void modernBiomeWithNoEquivalentStillRegistersNeverMatch() {
        Map<String, Integer> defines = new HashMap<>();
        ShaderFrameStateFeeder.applyBiomeAliases(defines, fakeLegacyRegistry());
        assertEquals(ShaderFrameStateFeeder.BIOME_NEVER_MATCH, defines.get("BIOME_LUSH_CAVES"));
        assertEquals(ShaderFrameStateFeeder.BIOME_NEVER_MATCH, defines.get("BIOME_MANGROVE_SWAMP"));
        // The sentinel is neither a plausible registry id (non-negative) nor
        // -1, the unmapped convention other frame-state inputs use - so ==
        // never holds and != always does, whatever a pack compares it to.
        assertTrue(ShaderFrameStateFeeder.BIOME_NEVER_MATCH < -1);
    }

    @Test
    void registryEntriesWinOverTheAliasTable() {
        // A host that already registers the modern path itself (a modded or
        // remapped registry) keeps its own id - the alias never overwrites.
        Map<String, Integer> defines = new HashMap<>();
        defines.put("BIOME_BADLANDS", 900);
        ShaderFrameStateFeeder.applyBiomeAliases(defines, fakeLegacyRegistry());
        assertEquals(900, defines.get("BIOME_BADLANDS"));
    }

    @Test
    void aliasToAnAbsentLegacyNameStaysUnregistered() {
        // If the registry lacks the legacy target (stripped registry), the
        // alias emits nothing rather than inventing an id.
        Map<String, Integer> defines = new HashMap<>();
        ShaderFrameStateFeeder.applyBiomeAliases(defines, new HashMap<>());
        assertFalse(defines.containsKey("BIOME_SNOWY_PLAINS"));
        // ...but never-match biomes still register - they need no target.
        assertEquals(ShaderFrameStateFeeder.BIOME_NEVER_MATCH, defines.get("BIOME_DEEP_DARK"));
    }

    @Test
    void feedSeatAppliesAliasesOverTheRegistryMap() throws Exception {
        // Structural pin per AGENTS.md: fillBiomeDefineIds needs the live MC
        // registry, so this asserts the call seat at the source seam instead
        // of executing it.
        Path src = Paths.get("src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        if (!Files.exists(src)) {
            src = Paths.get("forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        }
        String body = new String(Files.readAllBytes(src));
        int fill = body.indexOf("private static void fillBiomeDefineIds");
        assertTrue(fill >= 0, "fillBiomeDefineIds present");
        String tail = body.substring(fill, body.indexOf("BIOME_NEVER_MATCH"));
        assertTrue(tail.contains("applyBiomeAliases(state.biomeIdsByDefine, idsByRegistryName)"),
                "fill applies the alias table over the registry-derived ids");
        assertTrue(tail.contains("idsByRegistryName.putIfAbsent"),
                "fill records full registry names for the alias lookup");
    }
}
