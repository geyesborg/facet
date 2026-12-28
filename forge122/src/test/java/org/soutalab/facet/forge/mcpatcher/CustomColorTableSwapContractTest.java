package org.soutalab.facet.forge.mcpatcher;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import net.minecraft.block.material.MapColor;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.item.EnumDyeColor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CustomColors;
import org.soutalab.facet.core.mcpatcher.McPatcherProperties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the reload-time map/dye/sheep table swap (#2730/#2743,
 * Souta's option-1 ruling): exact restore on pack removal and on a
 * failed application, and capture-once originals that a leaked pack
 * colour can never replace. Executes the production swap against
 * the real vanilla tables; every test restores afterwards.
 *
 * <p>The shipped-name test reads the production class bytes because
 * the shape is the contract there, as in DualFormHookNamesTest: the
 * dev/test tables are MCP-named, so only the constant pool can prove
 * the resolver also tries the SRG names the shipped runtime carries.
 * The fake-table tests execute the resolver itself against SRG-only
 * and MCP-only field shapes.</p>
 */
class CustomColorTableSwapContractTest {

    @AfterEach
    void restoreVanilla() {
        assertEquals(List.of(), CustomColorTableSwap.restore());
    }

    @Test
    void applyWritesTablesAndRemovalRestoresExactly() {
        int vanillaGrass = MapColor.GRASS.colorValue;
        int vanillaRed = EnumDyeColor.RED.getColorValue();
        float[] vanillaComponents = EnumDyeColor.RED.getColorComponentValues().clone();

        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "map.grass=112233\ndye.red=FF8000\n"));
        assertEquals(List.of(), CustomColorTableSwap.apply(colors));
        assertEquals(0x112233, MapColor.GRASS.colorValue);
        assertEquals(0xFF8000, EnumDyeColor.RED.getColorValue());
        assertArrayEquals(new float[] {1.0F, 0x80 / 255.0F, 0.0F},
                EnumDyeColor.RED.getColorComponentValues(), 0.0F);

        // Pack removal: applying no colours restores vanilla exactly.
        assertEquals(List.of(), CustomColorTableSwap.apply((CustomColors) null));
        assertEquals(vanillaGrass, MapColor.GRASS.colorValue);
        assertEquals(vanillaRed, EnumDyeColor.RED.getColorValue());
        assertArrayEquals(vanillaComponents,
                EnumDyeColor.RED.getColorComponentValues(), 0.0F);
    }

    @Test
    void failedApplicationRestoresVanillaAndNamesTheEntry() {
        int vanillaGrass = MapColor.GRASS.colorValue;
        assertEquals(List.of(), CustomColorTableSwap.apply(
                Map.of(MapColor.GRASS.colorIndex, 0x112233), Map.of()));
        assertEquals(0x112233, MapColor.GRASS.colorValue);

        // One unwritable entry fails the whole application: no
        // partial write, and the previous pack's colour is gone.
        List<String> failures = CustomColorTableSwap.apply(
                Map.of(MapColor.GRASS.colorIndex, 0x445566, 999, 0x778899),
                Map.of());
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("999"), failures.toString());
        assertEquals(vanillaGrass, MapColor.GRASS.colorValue);
    }

    @Test
    void originalsAreCapturedOnceNeverRecaptured() {
        int vanillaGrass = MapColor.GRASS.colorValue;
        assertEquals(List.of(), CustomColorTableSwap.apply(
                Map.of(MapColor.GRASS.colorIndex, 0x112233), Map.of()));
        assertEquals(List.of(), CustomColorTableSwap.apply(
                Map.of(MapColor.GRASS.colorIndex, 0x445566), Map.of()));
        assertEquals(0x445566, MapColor.GRASS.colorValue);
        assertEquals(List.of(), CustomColorTableSwap.restore());
        assertEquals(vanillaGrass, MapColor.GRASS.colorValue);
    }

    @Test
    void keysDroppedByTheNextPackRevert() {
        int vanillaGrass = MapColor.GRASS.colorValue;
        int vanillaSand = MapColor.SAND.colorValue;
        assertEquals(List.of(), CustomColorTableSwap.apply(Map.of(
                MapColor.GRASS.colorIndex, 0x112233,
                MapColor.SAND.colorIndex, 0x445566), Map.of()));
        assertEquals(List.of(), CustomColorTableSwap.apply(
                Map.of(MapColor.SAND.colorIndex, 0x778899), Map.of()));
        assertEquals(vanillaGrass, MapColor.GRASS.colorValue);
        assertEquals(0x778899, MapColor.SAND.colorValue);
        assertEquals(List.of(), CustomColorTableSwap.restore());
        assertEquals(vanillaSand, MapColor.SAND.colorValue);
    }

    @Test
    void sheepApplyWritesFleeceTableAndRemovalRestoresExactly() {
        float[][] fleece = CustomColorTableSwap.findFleeceTable(EntitySheep.class);
        assertNotNull(fleece);
        // Vanilla white fleece is the special 230/255 grey, not the
        // white dye components: proves the resolver found the sheep
        // colour holder, not some other dye-keyed map.
        assertArrayEquals(new float[] {0.9019608F, 0.9019608F, 0.9019608F},
                fleece[EnumDyeColor.WHITE.getMetadata()], 0.0F);
        float[] vanillaRed = fleece[EnumDyeColor.RED.getMetadata()].clone();
        float[] vanillaWhite = fleece[EnumDyeColor.WHITE.getMetadata()].clone();

        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "sheep.red=FF8000\n"));
        assertEquals(List.of(), CustomColorTableSwap.apply(colors));
        assertArrayEquals(new float[] {1.0F, 0x80 / 255.0F, 0.0F},
                fleece[EnumDyeColor.RED.getMetadata()], 0.0F);
        // Undeclared colours keep their vanilla fleece values.
        assertArrayEquals(vanillaWhite,
                fleece[EnumDyeColor.WHITE.getMetadata()], 0.0F);

        assertEquals(List.of(), CustomColorTableSwap.apply((CustomColors) null));
        assertArrayEquals(vanillaRed,
                fleece[EnumDyeColor.RED.getMetadata()], 0.0F);
    }

    @Test
    void dyeOnlyPackDoesNotMoveSheep() {
        float[][] fleece = CustomColorTableSwap.findFleeceTable(EntitySheep.class);
        assertNotNull(fleece);
        float[] vanillaRed = fleece[EnumDyeColor.RED.getMetadata()].clone();

        // Sheep wool reads the fleece table, not EnumDyeColor, and
        // the era sheep/dye keys and defaults are separate (#2743).
        assertEquals(List.of(), CustomColorTableSwap.apply(
                CustomColors.parse(McPatcherProperties.parse("dye.red=FF8000\n"))));
        assertEquals(0xFF8000, EnumDyeColor.RED.getColorValue());
        assertArrayEquals(vanillaRed,
                fleece[EnumDyeColor.RED.getMetadata()], 0.0F);
    }

    @Test
    void failedSheepApplicationRestoresVanillaAndNamesTheEntry() {
        float[][] fleece = CustomColorTableSwap.findFleeceTable(EntitySheep.class);
        assertNotNull(fleece);
        float[] vanillaRed = fleece[EnumDyeColor.RED.getMetadata()].clone();
        assertEquals(List.of(), CustomColorTableSwap.apply(
                Map.of(), Map.of(), Map.of(14, 0x112233)));
        List<String> failures = CustomColorTableSwap.apply(
                Map.of(), Map.of(), Map.of(14, 0x445566, 99, 0x778899));
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).contains("99"), failures.toString());
        assertArrayEquals(vanillaRed,
                fleece[EnumDyeColor.RED.getMetadata()], 0.0F);
    }

    /** One static float[16][3]: the fleece-table shape. */
    private static final class FleeceShape {
        private static final float[][] TABLE = new float[16][3];
        private static final float[][] WRONG_ROWS = new float[16][2];
        private final float[][] instanceTable = new float[16][3];
    }

    /** Two static float[16][3] fields: ambiguous, must refuse. */
    private static final class AmbiguousFleeceShape {
        private static final float[][] FIRST = new float[16][3];
        private static final float[][] SECOND = new float[16][3];
    }

    private static java.util.EnumMap<EnumDyeColor, float[]> dyeRows() {
        java.util.EnumMap<EnumDyeColor, float[]> rows =
                new java.util.EnumMap<>(EnumDyeColor.class);
        for (EnumDyeColor dye : EnumDyeColor.values()) {
            rows.put(dye, new float[] {dye.getMetadata(), 0.0F, 0.0F});
        }
        return rows;
    }

    /** The 1.12.2 vanilla shape: a static dye-to-RGB map. */
    private static final class FleeceMapShape {
        private static final Map<EnumDyeColor, float[]> ROWS = dyeRows();
        private static final Map<String, float[]> NOT_DYE_KEYED = Map.of();
    }

    /** A table and a map together: ambiguous, must refuse. */
    private static final class AmbiguousMapShape {
        private static final float[][] TABLE = new float[16][3];
        private static final Map<EnumDyeColor, float[]> ROWS = dyeRows();
    }

    /** One row shared by every dye: writing one moves all, refuse. */
    private static final class SharedRowShape {
        private static final Map<EnumDyeColor, float[]> ROWS = sharedRows();

        private static Map<EnumDyeColor, float[]> sharedRows() {
            java.util.EnumMap<EnumDyeColor, float[]> rows =
                    new java.util.EnumMap<>(EnumDyeColor.class);
            float[] shared = new float[3];
            for (EnumDyeColor dye : EnumDyeColor.values()) {
                rows.put(dye, shared);
            }
            return rows;
        }
    }

    @Test
    void fleeceTableResolvesByUniqueShapeOnly() {
        assertNotNull(CustomColorTableSwap.findFleeceTable(FleeceShape.class));
        assertNull(CustomColorTableSwap.findFleeceTable(AmbiguousFleeceShape.class));
        assertNull(CustomColorTableSwap.findFleeceTable(McpTable.class));
        // Map form: rows come back indexed by dye metadata and are
        // the map's own arrays, so component writes land in it.
        float[][] rows = CustomColorTableSwap.findFleeceTable(FleeceMapShape.class);
        assertNotNull(rows);
        assertEquals(EnumDyeColor.RED.getMetadata(),
                rows[EnumDyeColor.RED.getMetadata()][0], 0.0F);
        assertTrue(rows[EnumDyeColor.RED.getMetadata()]
                == FleeceMapShape.ROWS.get(EnumDyeColor.RED));
        assertNull(CustomColorTableSwap.findFleeceTable(AmbiguousMapShape.class));
        assertNull(CustomColorTableSwap.findFleeceTable(SharedRowShape.class));
    }

    /** Shipped-runtime shape: SRG field names only, no MCP names. */
    private static final class SrgTable {
        private final int field_76291_p = 0x112233;
        private final int field_193351_w = 0x445566;
        private final float[] field_193352_x = {1.0F, 0.0F, 0.0F};
    }

    /** Dev/test shape: MCP field names only, no SRG names. */
    private static final class McpTable {
        private final int colorValue = 0x112233;
        private final float[] colorComponentValues = {1.0F, 0.0F, 0.0F};
    }

    @Test
    void resolverFindsSrgOnlyFields() throws Exception {
        SrgTable table = new SrgTable();
        Field map = CustomColorTableSwap.findField(
                SrgTable.class, "field_76291_p", "colorValue");
        assertNotNull(map);
        assertEquals(0x112233, map.getInt(table));
        Field dye = CustomColorTableSwap.findField(
                SrgTable.class, "field_193351_w", "colorValue");
        assertNotNull(dye);
        assertEquals(0x445566, dye.getInt(table));
        Field components = CustomColorTableSwap.findField(
                SrgTable.class, "field_193352_x", "colorComponentValues");
        assertNotNull(components);
        assertArrayEquals(new float[] {1.0F, 0.0F, 0.0F},
                (float[]) components.get(table), 0.0F);
    }

    @Test
    void resolverFallsBackToMcpFieldsAndRefusesMissingOnes() {
        Field map = CustomColorTableSwap.findField(
                McpTable.class, "field_76291_p", "colorValue");
        assertNotNull(map);
        assertEquals("colorValue", map.getName());
        assertNull(CustomColorTableSwap.findField(
                McpTable.class, "field_193351_w", "noSuchField"));
    }

    @Test
    void resolverTriesTheShippedSrgNames() throws Exception {
        String bytes;
        try (InputStream in = CustomColorTableSwap.class.getResourceAsStream(
                "CustomColorTableSwap.class")) {
            assertNotNull(in);
            bytes = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
        // mcp_stable 39: MapColor.colorValue, EnumDyeColor.colorValue,
        // EnumDyeColor.colorComponentValues.
        for (String srgName : List.of(
                "field_76291_p", "field_193351_w", "field_193352_x")) {
            assertTrue(bytes.contains(srgName),
                    "resolver never tries shipped name " + srgName);
        }
    }
}
