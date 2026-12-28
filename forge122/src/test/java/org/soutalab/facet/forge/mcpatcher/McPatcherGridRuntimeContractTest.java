package org.soutalab.facet.forge.mcpatcher;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import javax.imageio.ImageIO;

import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CustomColors;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherProperties;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the production {@code palette.format=grid}
 * caller (#2742): {@link McPatcherRuntime#customColor}'s grid branch
 * and the {@code install} palette decode feeding it, against the real
 * registered grass block and biomes. The core resolver's sampling
 * arithmetic is pinned in {@code CustomColorsGridContractTest}; here
 * the era-id lookup, height threading, null-world fallback and the
 * warn-once latch are exercised through the seats that run in game.
 * A grid pack's support state is consumed, not staged: the key leaves
 * the unsupported-key census and the decoded palette answers.
 */
class McPatcherGridRuntimeContractTest {

    private static final int VANILLA = 0x208030;
    private static final String COLOR_PROPERTIES =
            "assets/minecraft/mcpatcher/color.properties";
    private static final String GRASS_PALETTE =
            "assets/minecraft/mcpatcher/colormap/grass.png";

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
        // Plains is era biome id 1; register it if the bare bootstrap
        // left the biome registry empty.
        if (Biome.getIdForBiome(Biomes.PLAINS) < 0) {
            Biome.REGISTRY.register(1,
                    new ResourceLocation("minecraft", "plains"), Biomes.PLAINS);
        }
    }

    @AfterEach
    void clearRuntime() {
        McPatcherRuntime.clear();
    }

    /** 4x3 grid palette; pixel value encodes 0x100000 + y*0x100 + x. */
    private static byte[] gridPng() throws Exception {
        BufferedImage image = new BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 4; x++) {
                image.setRGB(x, y, 0xFF000000 | 0x100000 + y * 0x100 + x);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static CustomColors installGrid(String extra) throws Exception {
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "palette.format=grid\ngrass.palette=colormap/grass.png\n" + extra));
        McPatcherRuntime.install(
                new McPatcherPackIndex(List.of(), List.of(),
                        List.of(COLOR_PROPERTIES), colors),
                PackResourceSource.ofMap(Map.of(GRASS_PALETTE, gridPng())));
        return colors;
    }

    private static IBlockAccess worldIn(Biome biome) {
        return (IBlockAccess) Proxy.newProxyInstance(
                McPatcherGridRuntimeContractTest.class.getClassLoader(),
                new Class<?>[] {IBlockAccess.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getBiome")) {
                        return biome;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) {
                        return false;
                    }
                    if (type.isPrimitive()) {
                        return 0;
                    }
                    return null;
                });
    }

    private static Biome idLessBiome() {
        // Biome is abstract in 1.12.2; an anonymous subclass is
        // the concrete unregistered instance this leg needs.
        Biome biome = new Biome(new Biome.BiomeProperties("modded")) {
        };
        biome.setRegistryName(new ResourceLocation("example", "modded"));
        return biome;
    }

    @Test
    void gridPaletteDecodesThroughInstallAndSamplesBiomeIdAndHeight() throws Exception {
        CustomColors colors = installGrid("");
        // Consumption evidence: grid is honoured, so it leaves the
        // unsupported-key census the loader warns from.
        assertEquals(List.of(), McPatcherRuntime.ignoredCustomColorKeys(colors));
        assertTrue(McPatcherRuntime.hasCustomColors());
        // Plains (era id 1): y=0 is the top row, sea level tops out
        // at the bottom row of the 3-tall palette.
        assertEquals(0x100001, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), worldIn(Biomes.PLAINS),
                new BlockPos(0, 0, 0), VANILLA));
        assertEquals(0x100201, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), worldIn(Biomes.PLAINS),
                new BlockPos(0, 64, 0), VANILLA));
        assertFalse(McPatcherRuntime.gridFallbackWarningFired());
    }

    @Test
    void nullWorldFallsBackToVanillaAndWarnsOnce() throws Exception {
        installGrid("");
        assertFalse(McPatcherRuntime.gridFallbackWarningFired());
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), null, null, VANILLA));
        assertTrue(McPatcherRuntime.gridFallbackWarningFired());
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), null, null, VANILLA));
    }

    @Test
    void nullWorldDoesNotWarnForAChannelWithNoGridContent() throws Exception {
        // Foliage-only grid pack: a grass block loses nothing on the
        // null-world call, so no vanilla-fallback warning may fire.
        CustomColors colors = CustomColors.parse(McPatcherProperties.parse(
                "palette.format=grid\nfoliage=112233\n"));
        McPatcherRuntime.install(
                new McPatcherPackIndex(List.of(), List.of(),
                        List.of(COLOR_PROPERTIES), colors), null);
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), null, null, VANILLA));
        assertFalse(McPatcherRuntime.gridFallbackWarningFired());
    }

    @Test
    void idLessBiomeWithFixedColourAnswersFixedWithoutWarning() throws Exception {
        installGrid("grass=445566\n");
        assertEquals(0x445566, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), worldIn(idLessBiome()),
                new BlockPos(0, 64, 0), VANILLA));
        assertFalse(McPatcherRuntime.gridFallbackWarningFired());
    }

    @Test
    void idLessBiomeWithoutFixedColourFallsBackAndWarnsOnce() throws Exception {
        installGrid("");
        assertEquals(VANILLA, McPatcherRuntime.customColor(
                Blocks.GRASS.getDefaultState(), worldIn(idLessBiome()),
                new BlockPos(0, 64, 0), VANILLA));
        assertTrue(McPatcherRuntime.gridFallbackWarningFired());
    }

    @Test
    void warningClaimIsAtomicAndTiedToTheInstalledPack() throws Exception {
        CustomColors first = installGrid("");
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> claims = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                claims.add(pool.submit(() -> {
                    start.await();
                    return McPatcherRuntime.claimGridFallbackWarning(first);
                }));
            }
            start.countDown();
            int won = 0;
            for (Future<Boolean> claim : claims) {
                if (claim.get()) {
                    won++;
                }
            }
            assertEquals(1, won, "exactly one mesh worker may claim the warning");
        } finally {
            pool.shutdownNow();
        }
        // A reinstall is a new generation with its own warning; the
        // superseded pack can no longer claim.
        CustomColors second = installGrid("");
        assertFalse(McPatcherRuntime.claimGridFallbackWarning(first));
        assertTrue(McPatcherRuntime.claimGridFallbackWarning(second));
        assertFalse(McPatcherRuntime.claimGridFallbackWarning(second));
    }
}
