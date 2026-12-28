package org.soutalab.facet.forge.mcpatcher;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import net.minecraft.block.material.MapColor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BannerTextures;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.util.ResourceLocation;
import org.soutalab.facet.core.mcpatcher.CustomColors;

/**
 * Reload-time {@code map.*}/{@code dye.*}/{@code sheep.*} table swap
 * (#2730, Souta's option-1 ruling; sheep #2743): pack colours are
 * written into the vanilla {@link MapColor} / {@link EnumDyeColor}
 * tables and vanilla's separate sheep fleece table on pack install
 * so every consumer (map items, banners, collars, shulker boxes,
 * beds, tinting, modded readers; sheep wool for {@code sheep.*})
 * honours them at once, and the captured vanilla values are restored
 * exactly on pack removal, reload, or a failed application. Sheep
 * wool does not read {@link EnumDyeColor}, so {@code dye.*} alone
 * never moves sheep; the era keys and defaults are separate.
 *
 * <p>The ruling's conditions are the contract here: vanilla values
 * are captured once, before the first swap, and never re-captured,
 * so a leaked pack colour can never become the captured original;
 * application validates every entry before any table entry is
 * written, and a failed application restores the vanilla values
 * instead of leaving a half-swapped table; an entry that cannot be
 * written is named in the returned failures, never skipped silently.
 * Reload-time only: nothing here runs on a render path.</p>
 */
final class CustomColorTableSwap {

    private static Field mapColorValue;
    private static Field dyeColorValue;
    private static Field dyeComponents;
    private static boolean fieldsResolved;

    private static float[][] fleeceTable;
    private static boolean fleeceResolved;

    private static int[] capturedMap;
    private static int[] capturedDye;
    private static float[][] capturedDyeComponents;
    private static float[][] capturedFleece;

    private CustomColorTableSwap() {}

    /** Applies one pack's colours; empty list means every entry landed. */
    static synchronized List<String> apply(CustomColors colors) {
        return apply(colors == null ? Map.of() : colors.mapColors(),
                colors == null ? Map.of() : colors.dyeColors(),
                colors == null ? Map.of() : colors.sheepColors());
    }

    static synchronized List<String> apply(Map<Integer, Integer> mapColors,
                                           Map<Integer, Integer> dyeColors) {
        return apply(mapColors, dyeColors, Map.of());
    }

    static synchronized List<String> apply(Map<Integer, Integer> mapColors,
                                           Map<Integer, Integer> dyeColors,
                                           Map<Integer, Integer> sheepColors) {
        List<String> failures = validate(mapColors, dyeColors, sheepColors);
        if (!failures.isEmpty()) {
            // Transactional: a failed reload restores vanilla exactly
            // rather than keeping the previous pack's colours.
            failures.addAll(restoreLocked());
            return failures;
        }
        captureOnce();
        failures.addAll(restoreLocked());
        if (!failures.isEmpty()) {
            return failures;
        }
        for (Map.Entry<Integer, Integer> e : mapColors.entrySet()) {
            try {
                mapColorValue.setInt(MapColor.COLORS[e.getKey()], e.getValue());
            } catch (ReflectiveOperationException | RuntimeException ex) {
                failures.add("map index " + e.getKey() + " (" + ex + ")");
            }
        }
        for (Map.Entry<Integer, Integer> e : dyeColors.entrySet()) {
            try {
                writeDye(EnumDyeColor.values()[e.getKey()], e.getValue());
            } catch (ReflectiveOperationException | RuntimeException ex) {
                failures.add("dye metadata " + e.getKey() + " (" + ex + ")");
            }
        }
        for (Map.Entry<Integer, Integer> e : sheepColors.entrySet()) {
            try {
                writeComponents(fleeceTable[e.getKey()], e.getValue());
            } catch (RuntimeException ex) {
                failures.add("sheep metadata " + e.getKey() + " (" + ex + ")");
            }
        }
        if (!failures.isEmpty()) {
            failures.addAll(restoreLocked());
        } else if (!dyeColors.isEmpty()) {
            invalidateBannerCaches();
        }
        return failures;
    }

    /** Restores the captured vanilla values; a no-op before the first swap. */
    static synchronized List<String> restore() {
        return restoreLocked();
    }

    private static List<String> validate(Map<Integer, Integer> mapColors,
                                         Map<Integer, Integer> dyeColors,
                                         Map<Integer, Integer> sheepColors) {
        List<String> failures = new ArrayList<>();
        if (mapColors == null) {
            failures.add("map colours table is null");
        }
        if (dyeColors == null) {
            failures.add("dye colours table is null");
        }
        if (sheepColors == null) {
            failures.add("sheep colours table is null");
        }
        if (!failures.isEmpty()) {
            return failures;
        }
        if (!resolveFields()) {
            for (Integer index : mapColors.keySet()) {
                failures.add("map index " + index + " (colorValue field unavailable)");
            }
            for (Integer index : dyeColors.keySet()) {
                failures.add("dye metadata " + index + " (colorValue field unavailable)");
            }
            return failures;
        }
        for (Map.Entry<Integer, Integer> e : mapColors.entrySet()) {
            Integer index = e.getKey();
            if (index == null || e.getValue() == null
                    || index < 0 || index >= MapColor.COLORS.length
                    || MapColor.COLORS[index] == null
                    || MapColor.COLORS[index].colorIndex != index) {
                failures.add("map index " + index + " (no such MapColor entry)");
            }
        }
        EnumDyeColor[] dyes = EnumDyeColor.values();
        for (Map.Entry<Integer, Integer> e : dyeColors.entrySet()) {
            Integer index = e.getKey();
            if (index == null || e.getValue() == null
                    || index < 0 || index >= dyes.length
                    || dyes[index].getMetadata() != index) {
                failures.add("dye metadata " + index + " (no such EnumDyeColor entry)");
            }
        }
        if (!sheepColors.isEmpty() && fleeceTable() == null) {
            for (Integer index : sheepColors.keySet()) {
                failures.add("sheep metadata " + index
                        + " (fleece colour table unavailable)");
            }
            return failures;
        }
        for (Map.Entry<Integer, Integer> e : sheepColors.entrySet()) {
            Integer index = e.getKey();
            if (index == null || e.getValue() == null
                    || index < 0 || index >= fleeceTable.length
                    || fleeceTable[index] == null || fleeceTable[index].length < 3) {
                failures.add("sheep metadata " + index
                        + " (no such fleece colour entry)");
            }
        }
        return failures;
    }

    /**
     * Vanilla's sheep fleece colours, resolved by shape. There is
     * no {@code float[16][3]} table on {@link EntitySheep} in
     * 1.12.2 (the first shape tried here; CI proved it absent):
     * the wool colours live in a static
     * {@code Map<EnumDyeColor, float[3]>} built once from the dye
     * components, which is also why a later {@code dye.*} swap
     * cannot move sheep. A name literal would need the shipped SRG
     * spelling and could silently miss there (the Dec 26 MCP-only
     * failures); shape cannot. A missing or ambiguous candidate
     * resolves to null and sheep entries are refused by name
     * instead of guessed at.
     */
    private static float[][] fleeceTable() {
        if (!fleeceResolved) {
            fleeceResolved = true;
            fleeceTable = findFleeceTable(EntitySheep.class);
        }
        return fleeceTable;
    }

    /**
     * The unique static fleece-colour holder's rows, indexed by
     * dye metadata, else null. Two shapes count: a static
     * {@code float[16][3]}, or a static map holding exactly one
     * {@code float[3]} row per {@link EnumDyeColor} (the 1.12.2
     * form; the returned array references the map's own rows, so
     * component writes land in the map vanilla reads). More than
     * one candidate of either shape is ambiguous and refuses.
     */
    static float[][] findFleeceTable(Class<?> type) {
        float[][] found = null;
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            Object value;
            try {
                field.setAccessible(true);
                value = field.get(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                continue;
            }
            float[][] table = null;
            if (value instanceof float[][] rows) {
                table = rows.length == 16 && rowsOk(rows) ? rows : null;
            } else if (value instanceof Map<?, ?> map) {
                table = fleeceRowsByMetadata(map);
            }
            if (table == null) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = table;
        }
        return found;
    }

    private static boolean rowsOk(float[][] rows) {
        for (float[] row : rows) {
            if (row == null || row.length != 3) {
                return false;
            }
        }
        return true;
    }

    /**
     * Rows of a dye-keyed colour map by dye metadata, or null
     * unless the map holds exactly the 16 dyes, each with its own
     * {@code float[3]} row. Indexing is by metadata, never by
     * map iteration order.
     */
    private static float[][] fleeceRowsByMetadata(Map<?, ?> map) {
        if (map.size() != 16) {
            return null;
        }
        float[][] rows = new float[16][];
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof EnumDyeColor dye)
                    || !(entry.getValue() instanceof float[] row)
                    || row.length != 3) {
                return null;
            }
            int metadata = dye.getMetadata();
            if (metadata < 0 || metadata >= rows.length
                    || rows[metadata] != null) {
                return null;
            }
            // A row shared between dyes would move both colours
            // when one is written; refuse rather than guess.
            for (float[] placed : rows) {
                if (placed == row) {
                    return null;
                }
            }
            rows[metadata] = row;
        }
        return rowsOk(rows) ? rows : null;
    }

    private static boolean resolveFields() {
        if (fieldsResolved) {
            return mapColorValue != null;
        }
        fieldsResolved = true;
        // Reflection names are string literals, so the remapper never
        // rewrites them: the shipped runtime is SRG-named and the MCP
        // names alone match nothing there (the #2730 live leg refused
        // every entry as "colorValue field unavailable"). Resolve the
        // shipped SRG name first, with the MCP name as the dev/test
        // fallback, the same dual form the mixin hooks carry. SRG
        // names are mcp_stable 39's: MapColor.colorValue,
        // EnumDyeColor.colorValue, EnumDyeColor.colorComponentValues.
        mapColorValue = findField(MapColor.class, "field_76291_p", "colorValue");
        dyeColorValue = findField(EnumDyeColor.class, "field_193351_w", "colorValue");
        dyeComponents = findField(EnumDyeColor.class, "field_193352_x",
                "colorComponentValues");
        if (mapColorValue == null || dyeColorValue == null || dyeComponents == null) {
            mapColorValue = null;
            dyeColorValue = null;
            dyeComponents = null;
            return false;
        }
        return true;
    }

    /** The field under its shipped SRG name, else its MCP name, else null. */
    static Field findField(Class<?> type, String srgName, String mcpName) {
        for (String name : new String[] {srgName, mcpName}) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Try the other naming form.
            }
        }
        return null;
    }

    private static void captureOnce() {
        if (capturedMap != null) {
            return;
        }
        capturedMap = new int[MapColor.COLORS.length];
        for (int i = 0; i < capturedMap.length; i++) {
            MapColor entry = MapColor.COLORS[i];
            capturedMap[i] = entry == null ? 0 : entry.colorValue;
        }
        EnumDyeColor[] dyes = EnumDyeColor.values();
        capturedDye = new int[dyes.length];
        capturedDyeComponents = new float[dyes.length][];
        for (int i = 0; i < dyes.length; i++) {
            capturedDye[i] = dyes[i].getColorValue();
            float[] components = dyes[i].getColorComponentValues();
            capturedDyeComponents[i] = components == null ? null : components.clone();
        }
        float[][] fleece = fleeceTable();
        if (fleece != null) {
            capturedFleece = new float[fleece.length][];
            for (int i = 0; i < fleece.length; i++) {
                capturedFleece[i] = fleece[i] == null ? null : fleece[i].clone();
            }
        }
    }

    private static List<String> restoreLocked() {
        List<String> failures = new ArrayList<>();
        if (capturedMap == null) {
            return failures;
        }
        if (!resolveFields()) {
            failures.add("vanilla map/dye restore (colorValue field unavailable)");
            return failures;
        }
        for (int i = 0; i < capturedMap.length; i++) {
            if (MapColor.COLORS[i] == null) {
                continue;
            }
            try {
                mapColorValue.setInt(MapColor.COLORS[i], capturedMap[i]);
            } catch (ReflectiveOperationException | RuntimeException e) {
                failures.add("map index " + i + " restore (" + e + ")");
            }
        }
        boolean dyeChanged = false;
        EnumDyeColor[] dyes = EnumDyeColor.values();
        for (int i = 0; i < capturedDye.length && i < dyes.length; i++) {
            try {
                if (dyeColorValue.getInt(dyes[i]) != capturedDye[i]) {
                    dyeChanged = true;
                }
                dyeColorValue.setInt(dyes[i], capturedDye[i]);
                float[] captured = capturedDyeComponents[i];
                float[] live = (float[]) dyeComponents.get(dyes[i]);
                if (captured != null && live != null) {
                    System.arraycopy(captured, 0, live, 0,
                            Math.min(captured.length, live.length));
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                dyeChanged = true;
                failures.add("dye metadata " + i + " restore (" + e + ")");
            }
        }
        if (capturedFleece != null) {
            float[][] fleece = fleeceTable();
            if (fleece == null) {
                failures.add("vanilla sheep restore (fleece colour table unavailable)");
            } else {
                for (int i = 0; i < capturedFleece.length && i < fleece.length; i++) {
                    float[] captured = capturedFleece[i];
                    if (captured != null && fleece[i] != null) {
                        System.arraycopy(captured, 0, fleece[i], 0,
                                Math.min(captured.length, fleece[i].length));
                    }
                }
            }
        }
        // Only a table that actually moved can make a cached banner texture stale: a reload with no
        // dye swap must not evict and re-decode every cached banner/shield texture.
        if (dyeChanged) {
            invalidateBannerCaches();
        }
        return failures;
    }

    /**
     * Clears cached banner and shield textures after a dye-table swap or
     * restore so already-cached banners regenerate with the active table
     * immediately instead of lagging by one resource reload (#6232).
     */
    static void invalidateBannerCaches() {
        Minecraft mc = null;
        try {
            mc = Minecraft.getMinecraft();
        } catch (Throwable ignored) {
            // Headless contract tests run without a Minecraft instance.
        }
        TextureManager textures = mc == null ? null : mc.getTextureManager();
        Consumer<ResourceLocation> delete = textures == null ? null : textures::deleteTexture;
        invalidateBannerCache(BannerTextures.BANNER_DESIGNS, delete);
        invalidateBannerCache(BannerTextures.SHIELD_DESIGNS, delete);
    }

    static int invalidateBannerCache(Object cache, Consumer<ResourceLocation> deleteTexture) {
        if (cache == null) {
            return 0;
        }
        Field mapField = findField(cache.getClass(), "field_187479_a", "cacheMap");
        if (mapField == null) {
            return 0;
        }
        Object raw;
        try {
            raw = mapField.get(cache);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
            return 0;
        }
        int cleared = 0;
        Field locField = null;
        for (Object entry : map.values()) {
            if (entry != null && deleteTexture != null) {
                if (locField == null) {
                    locField = findField(entry.getClass(), "field_187484_b", "textureLocation");
                }
                if (locField != null) {
                    try {
                        Object loc = locField.get(entry);
                        if (loc instanceof ResourceLocation rl) {
                            deleteTexture.accept(rl);
                        }
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Still clear the map entry so it regenerates.
                    }
                }
            }
            cleared++;
        }
        map.clear();
        return cleared;
    }

    private static void writeDye(EnumDyeColor dye, int colour)
            throws ReflectiveOperationException {
        dyeColorValue.setInt(dye, colour);
        writeComponents((float[]) dyeComponents.get(dye), colour);
    }

    private static void writeComponents(float[] live, int colour) {
        if (live != null && live.length >= 3) {
            live[0] = ((colour >> 16) & 0xFF) / 255.0F;
            live[1] = ((colour >> 8) & 0xFF) / 255.0F;
            live[2] = (colour & 0xFF) / 255.0F;
        }
    }
}
