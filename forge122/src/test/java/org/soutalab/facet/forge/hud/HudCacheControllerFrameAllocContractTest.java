package org.soutalab.facet.forge.hud;

import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.scoreboard.IScoreCriteria;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Per-frame allocation contract for {@link HudCacheController} (#6856): the
 * frame head reuses its {@code ScaledResolution}, the potion signature reuses
 * controller-owned scratch instead of allocating {@code int[effects.size()]},
 * and the sidebar signature folds the sorted scores without {@code int[]}
 * value/entry arrays.
 * <p>
 * The headless suite cannot construct a live {@code Minecraft}, so the
 * frame-head cache condition and the absence of per-frame array allocations
 * are pinned structurally (the code's allocation shape is the contract per
 * AGENTS.md); the potion scratch growth/clearing path, the scoreboard signature
 * parity, and the allocation-free fold helpers execute production code.
 */
class HudCacheControllerFrameAllocContractTest {

    private static final String CONTROLLER_SOURCE =
            "forge122/src/main/java/org/soutalab/facet/forge/hud/HudCacheController.java";

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static String source() throws IOException {
        return Files.readString(findRepoFile(CONTROLLER_SOURCE)).replace("\r\n", "\n");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        for (String candidate : new String[] {repoRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    /** The body of one method: from its declaration marker to the next marker. */
    private static String bodyBetween(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        assertTrue(start >= 0, "marker not found: " + startMarker);
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertTrue(end > start, "end marker not found after: " + startMarker);
        return text.substring(start, end);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0;
                at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static HudCacheController controller() {
        HudCacheController.RuntimeBridge bridge =
                (HudCacheController.RuntimeBridge) Proxy.newProxyInstance(
                        HudCacheController.RuntimeBridge.class.getClassLoader(),
                        new Class<?>[] {HudCacheController.RuntimeBridge.class},
                        (proxy, method, args) -> {
                            Class<?> type = method.getReturnType();
                            if (type == boolean.class) {
                                return false;
                            }
                            if (type == long.class) {
                                return 0L;
                            }
                            if (type == int.class) {
                                return 0;
                            }
                            return null;
                        });
        return new HudCacheController(bridge);
    }

    private static VanillaHudFingerprint.Fields fieldsOf(HudCacheController controller)
            throws ReflectiveOperationException {
        Field fields = HudCacheController.class.getDeclaredField("fields");
        fields.setAccessible(true);
        return (VanillaHudFingerprint.Fields) fields.get(controller);
    }

    private static int[] scratchOf(HudCacheController controller, String name)
            throws ReflectiveOperationException {
        Field field = HudCacheController.class.getDeclaredField(name);
        field.setAccessible(true);
        return (int[]) field.get(controller);
    }

    /** A collection whose iterator is reused, so the measurement sees only the controller's work. */
    private static final class ReusableEffects extends AbstractCollection<PotionEffect> {
        private final List<PotionEffect> effects;
        private int cursor;
        private final Iterator<PotionEffect> iterator = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return cursor < effects.size();
            }

            @Override
            public PotionEffect next() {
                if (cursor >= effects.size()) {
                    throw new java.util.NoSuchElementException();
                }
                return effects.get(cursor++);
            }
        };

        ReusableEffects(List<PotionEffect> effects) {
            this.effects = effects;
        }

        @Override
        public int size() {
            return effects.size();
        }

        @Override
        public Iterator<PotionEffect> iterator() {
            cursor = 0;
            return iterator;
        }
    }

    private static com.sun.management.ThreadMXBean allocationAccounting() {
        java.lang.management.ThreadMXBean threads =
                java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(
                threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(
                accounting.isThreadAllocatedMemorySupported()
                        && accounting.isThreadAllocatedMemoryEnabled(),
                "per-thread allocation accounting is off");
        return accounting;
    }

    @Test
    void frameHeadReusesScaledResolutionUntilItsInputsChange() throws Exception {
        String source = source();
        String frameHead = bodyBetween(source,
                "public void frameHead()", "private ScaledResolution scaledResolution(Minecraft mc)");
        assertTrue(frameHead.contains("ScaledResolution resolution = scaledResolution(mc);"),
                "frameHead must read the cached resolution through its accessor");
        assertFalse(frameHead.contains("new ScaledResolution"),
                "frameHead must not construct a ScaledResolution per frame");

        String cache = bodyBetween(source,
                "private ScaledResolution scaledResolution(Minecraft mc)", "/** Frame tail");
        assertEquals(1, occurrences(source, "new ScaledResolution"),
                "the only ScaledResolution construction is the cache miss path");
        assertTrue(cache.contains("this.cachedResolution == null"));
        assertTrue(cache.contains("this.cachedResolutionMc != mc"),
                "a different Minecraft instance must never reuse the cached resolution");
        assertTrue(cache.contains("this.cachedResolutionDisplayWidth != mc.displayWidth"));
        assertTrue(cache.contains("this.cachedResolutionDisplayHeight != mc.displayHeight"));
        assertTrue(cache.contains("this.cachedResolutionGuiScale != guiScale"));
        assertTrue(cache.contains("this.cachedResolutionUnicode != unicode"),
                "Unicode state is also a ScaledResolution input and must invalidate the cache");

        assertTrue(source.contains("private ScaledResolution cachedResolution;"));
        assertTrue(source.contains("private Minecraft cachedResolutionMc;"));
        assertTrue(source.contains("private int cachedResolutionDisplayWidth = -1;"));
        assertTrue(source.contains("private int cachedResolutionDisplayHeight = -1;"));
        assertTrue(source.contains("private int cachedResolutionGuiScale = Integer.MIN_VALUE;"));
        assertTrue(source.contains("private boolean cachedResolutionUnicode;"));
    }

    @Test
    void fillFieldsAndScoreboardSignatureAvoidPerFrameArrays() throws Exception {
        String source = source();
        String fillFields = bodyBetween(source,
                "private void fillFields(Minecraft mc)",
                "void fillPotionSignature(Collection<PotionEffect> effects)");
        assertFalse(fillFields.contains("new int["),
                "fillFields must not allocate per-frame int arrays");
        assertTrue(fillFields.contains("fillPotionSignature(player.getActivePotionEffects())"),
                "fillFields must fill the potion signature through the reused scratch helper");
        assertTrue(fillFields.contains("scoreboardSignature(mc.world.getScoreboard())"),
                "fillFields must pass the scoreboard into the allocation-free signature");

        String fillPotion = bodyBetween(source,
                "void fillPotionSignature(Collection<PotionEffect> effects)",
                "private void ensurePotionScratch(int needed)");
        assertFalse(fillPotion.contains("new int["),
                "filling the potion signature must not allocate arrays per frame");
        assertTrue(fillPotion.contains("this.potionIdsScratch"));
        assertTrue(fillPotion.contains("this.potionAmpsScratch"));
        assertTrue(fillPotion.contains("ensurePotionScratch(effects.size())"));
        assertTrue(fillPotion.contains("Math.min(n, VanillaHudFingerprint.POTION_SLOTS)"));
        assertTrue(fillPotion.contains("ensurePotionScratch(n + 1)"),
                "a collection that grows during iteration must still grow scratch safely");

        String ensureScratch = bodyBetween(source,
                "private void ensurePotionScratch(int needed)",
                "static int scoreboardSignature(Scoreboard board)");
        assertTrue(ensureScratch.contains("needed <= this.potionIdsScratch.length"),
                "the steady-state scratch path must return without allocating");
        assertEquals(2, occurrences(ensureScratch, "new int[capacity]"));
        assertTrue(ensureScratch.contains("System.arraycopy(this.potionIdsScratch"),
                "growth must preserve entries already written before a mid-iteration grow");
        assertTrue(ensureScratch.contains("System.arraycopy(this.potionAmpsScratch"));

        String scoreboard = bodyBetween(source,
                "static int scoreboardSignature(Scoreboard board)", "\n}");
        assertFalse(scoreboard.contains("new int["),
                "scoreboardSignature must not allocate value/entry arrays");
        assertTrue(scoreboard.contains("board.getSortedScores(sidebar)"),
                "scoreboardSignature iterates the sorted scores once");
        assertTrue(scoreboard.contains("System.identityHashCode(sidebar.getName())"),
                "the objective identity input must remain identityHashCode(name)");
        assertTrue(scoreboard.contains("foldScoreboardStart("));
        assertTrue(scoreboard.contains("foldScoreboardEntry("));
        assertTrue(scoreboard.contains("playerName == null ? 0 : playerName.hashCode()"),
                "null player names must fold as entry id 0 like the legacy array path");
        assertTrue(scoreboard.contains("score.getScorePoints()"));

        assertTrue(source.contains(
                "private int[] potionIdsScratch = new int[VanillaHudFingerprint.POTION_SLOTS];"));
        assertTrue(source.contains(
                "private int[] potionAmpsScratch = new int[VanillaHudFingerprint.POTION_SLOTS];"));
    }

    @Test
    void potionScratchSortsGrowsClearsAndCopiesThePrefix() throws Exception {
        HudCacheController controller = controller();
        VanillaHudFingerprint.Fields fields = fieldsOf(controller);
        int[] initialIds = scratchOf(controller, "potionIdsScratch");
        int[] initialAmps = scratchOf(controller, "potionAmpsScratch");
        assertEquals(VanillaHudFingerprint.POTION_SLOTS, initialIds.length);
        assertEquals(initialIds.length, initialAmps.length);

        Arrays.fill(fields.potionId, 99);
        Arrays.fill(fields.potionAmplifier, 77);
        controller.fillPotionSignature(List.of(
                new PotionEffect(MobEffects.REGENERATION, 200, 1),
                new PotionEffect(MobEffects.SPEED, 200, 0),
                new PotionEffect(MobEffects.STRENGTH, 200, 2)));
        assertEquals(1, fields.potionId[0]);
        assertEquals(0, fields.potionAmplifier[0]);
        assertEquals(5, fields.potionId[1]);
        assertEquals(2, fields.potionAmplifier[1]);
        assertEquals(10, fields.potionId[2]);
        assertEquals(1, fields.potionAmplifier[2]);
        for (int i = 3; i < VanillaHudFingerprint.POTION_SLOTS; i++) {
            assertEquals(0, fields.potionId[i], "unused potion id slot " + i + " must clear");
            assertEquals(0, fields.potionAmplifier[i],
                    "unused potion amplifier slot " + i + " must clear");
        }
        assertSame(initialIds, scratchOf(controller, "potionIdsScratch"),
                "a small effect set reuses the controller scratch");
        assertSame(initialAmps, scratchOf(controller, "potionAmpsScratch"));

        controller.fillPotionSignature(Collections.emptyList());
        for (int i = 0; i < VanillaHudFingerprint.POTION_SLOTS; i++) {
            assertEquals(0, fields.potionId[i], "empty effects clear id slot " + i);
            assertEquals(0, fields.potionAmplifier[i], "empty effects clear amplifier slot " + i);
        }

        Potion[] ordered = {
                MobEffects.SPEED, MobEffects.SLOWNESS, MobEffects.HASTE,
                MobEffects.MINING_FATIGUE, MobEffects.STRENGTH, MobEffects.INSTANT_HEALTH,
                MobEffects.INSTANT_DAMAGE, MobEffects.JUMP_BOOST, MobEffects.NAUSEA,
                MobEffects.REGENERATION, MobEffects.RESISTANCE, MobEffects.FIRE_RESISTANCE,
                MobEffects.WATER_BREATHING, MobEffects.INVISIBILITY, MobEffects.BLINDNESS,
                MobEffects.NIGHT_VISION, MobEffects.HUNGER, MobEffects.WEAKNESS,
                MobEffects.POISON, MobEffects.WITHER};
        List<PotionEffect> large = new ArrayList<>();
        for (int i = ordered.length - 1; i >= 0; i--) {
            large.add(new PotionEffect(ordered[i], 200, i));
        }
        controller.fillPotionSignature(large);
        int[] grownIds = scratchOf(controller, "potionIdsScratch");
        int[] grownAmps = scratchOf(controller, "potionAmpsScratch");
        assertNotSame(initialIds, grownIds, "a set larger than POTION_SLOTS grows scratch");
        assertEquals(grownIds.length, grownAmps.length, "both scratch arrays grow together");
        assertTrue(grownIds.length >= large.size());
        for (int i = 0; i < VanillaHudFingerprint.POTION_SLOTS; i++) {
            assertEquals(i + 1, fields.potionId[i], "sorted potion id prefix slot " + i);
            assertEquals(i, fields.potionAmplifier[i],
                    "amplifier follows its potion id through the sort");
        }

        controller.fillPotionSignature(List.of(new PotionEffect(MobEffects.SPEED, 200, 3)));
        assertSame(grownIds, scratchOf(controller, "potionIdsScratch"),
                "the grown scratch never shrinks");
        assertEquals(1, fields.potionId[0]);
        assertEquals(3, fields.potionAmplifier[0]);
        for (int i = 1; i < VanillaHudFingerprint.POTION_SLOTS; i++) {
            assertEquals(0, fields.potionId[i], "shrinking clears id slot " + i);
            assertEquals(0, fields.potionAmplifier[i], "shrinking clears amplifier slot " + i);
        }

        // A collection that under-reports size() must still not overflow: the fill loop
        // grows the scratch again when it reaches the current capacity.
        Collection<PotionEffect> underReported = new AbstractCollection<>() {
            @Override
            public int size() {
                return 0;
            }

            @Override
            public Iterator<PotionEffect> iterator() {
                return large.iterator();
            }
        };
        HudCacheController fresh = controller();
        fresh.fillPotionSignature(underReported);
        VanillaHudFingerprint.Fields freshFields = fieldsOf(fresh);
        for (int i = 0; i < VanillaHudFingerprint.POTION_SLOTS; i++) {
            assertEquals(i + 1, freshFields.potionId[i]);
            assertEquals(i, freshFields.potionAmplifier[i]);
        }
    }

    @Test
    void scoreboardSignatureMatchesLegacyFoldOverSortedScores() throws Exception {
        assertEquals(0, HudCacheController.scoreboardSignature(null));

        Scoreboard board = new Scoreboard();
        ScoreObjective sidebar = board.addScoreObjective("sidebar", IScoreCriteria.DUMMY);
        board.setObjectiveInDisplaySlot(1, sidebar);
        assertEquals(VanillaHudFingerprint.foldScoreboardStart(
                        System.identityHashCode(sidebar.getName()), 0),
                HudCacheController.scoreboardSignature(board),
                "an objective with no scores folds as count 0 plus its identity");

        Score alpha = board.getOrCreateScore("alpha", sidebar);
        alpha.setScorePoints(5);
        Score bravo = board.getOrCreateScore("bravo", sidebar);
        bravo.setScorePoints(-2);
        Score charlie = board.getOrCreateScore("Charlie", sidebar);
        charlie.setScorePoints(5);
        Score nullNamed = board.getOrCreateScore("null_name", sidebar);
        nullNamed.setScorePoints(-999);
        Field playerName = Score.class.getDeclaredField("scorePlayerName");
        playerName.setAccessible(true);
        playerName.set(nullNamed, null);

        Collection<Score> sorted = board.getSortedScores(sidebar);
        int[] values = new int[sorted.size()];
        int[] entries = new int[sorted.size()];
        int i = 0;
        for (Score score : sorted) {
            values[i] = score.getScorePoints();
            entries[i] = score.getPlayerName() == null ? 0 : score.getPlayerName().hashCode();
            i++;
        }
        assertEquals(VanillaHudFingerprint.foldScoreboard(
                        System.identityHashCode(sidebar.getName()), values, entries),
                HudCacheController.scoreboardSignature(board),
                "the single-pass fold must equal the legacy value/entry array fold");

        board.setObjectiveInDisplaySlot(1, null);
        assertEquals(0, HudCacheController.scoreboardSignature(board),
                "an objective outside the sidebar slot contributes nothing");
    }

    @Test
    void steadyStatePotionFillAllocatesNothing() throws Exception {
        com.sun.management.ThreadMXBean accounting = allocationAccounting();
        HudCacheController controller = controller();
        Collection<PotionEffect> stable = new ReusableEffects(List.of(
                new PotionEffect(MobEffects.SPEED, 200, 0),
                new PotionEffect(MobEffects.REGENERATION, 200, 2),
                new PotionEffect(MobEffects.STRENGTH, 200, 1)));
        for (int i = 0; i < 2_000; i++) {
            controller.fillPotionSignature(stable);
        }
        long before = accounting.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 100_000; i++) {
            controller.fillPotionSignature(stable);
        }
        long allocated = accounting.getCurrentThreadAllocatedBytes() - before;
        assertTrue(allocated < 500_000L,
                "steady-state potion fill allocated " + allocated + " bytes over 100000 calls");
    }

    @Test
    void scoreboardFoldHelpersAllocateNothing() {
        com.sun.management.ThreadMXBean accounting = allocationAccounting();
        int[] values = {3, -7, 42, Integer.MAX_VALUE};
        int[] entries = {-1, 0, 17, Integer.MIN_VALUE};
        int expected = VanillaHudFingerprint.foldScoreboard(17, values, entries);
        for (int i = 0; i < 2_000; i++) {
            VanillaHudFingerprint.foldScoreboard(17, values, entries);
        }
        long before = accounting.getCurrentThreadAllocatedBytes();
        int folded = 0;
        for (int i = 0; i < 100_000; i++) {
            folded -= VanillaHudFingerprint.foldScoreboard(17, values, entries);
        }
        long allocated = accounting.getCurrentThreadAllocatedBytes() - before;
        assertEquals(expected * -100_000, folded,
                "the folded result stays live across the measurement loop");
        assertTrue(allocated < 500_000L,
                "scoreboard folding allocated " + allocated + " bytes over 100000 calls");
    }
}
