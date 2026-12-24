package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_GENERAL;
import static org.soutalab.facet.vulkan.RenderTargetRegistry.TargetFormatClass.RGBA8_UNORM;

/**
 * The ruling section 5.4 contract for the vanilla post receiver: the entity-outline chain is a
 * bundled (category A) target whose input is adopted at both ends, a refusal on a category-A chain
 * is counted with its reason and never silently falls back, and a non-bundled (category B) group
 * moves no loss counter at all. The mixin boundary itself is pinned by source contract, in the
 * shape the repo's other boundary contracts use: the mixin calls the coordinator's entrances, not
 * a monolith delegator, and the retired VulkanPostChain shape is gone from it.
 */
class VanillaPostChainContractTest {
    @Test
    void outlineUsesAdoptedImageAtBothEndsAndResolvesScratchInPassOrder() {
        var outline = target(1);
        var next = new AtomicLong(2);
        var specs = List.of(pass("entity_outline", 10, 11), pass("blur", 11, 12), pass("blit", 12, 10));
        var resolved = VanillaPostExecutor.resolvePasses(specs, supplied(10, outline),
                (width, height) -> fail("outline must never use the game image"), false,
                (width, height) -> target(next.getAndIncrement()));
        assertSame(outline, resolved.getFirst().inputs()[0]);
        assertSame(resolved.get(0).output(), resolved.get(1).inputs()[0]);
        assertSame(resolved.get(1).output(), resolved.get(2).inputs()[0]);
        assertSame(outline, resolved.getLast().output());
    }

    @Test
    void resolvePassesIntoReusesTheListAndFullyReplacesThePreviousFill() {
        var outline = target(1);
        var specs = List.of(pass("entity_outline", 10, 11), pass("blur", 11, 12), pass("blit", 12, 10));
        var reused = new java.util.ArrayList<VanillaPostExecutor.PassTargets>();
        reused.add(null);
        var firstIds = new AtomicLong(2);
        var first = VanillaPostExecutor.resolvePassesInto(reused, specs, supplied(10, outline),
                (width, height) -> fail("outline must never use the game image"), false,
                (width, height) -> target(firstIds.getAndIncrement()));
        assertSame(reused, first, "the fill variant returns the caller's list, not a fresh one");
        assertEquals(3, first.size(), "the stale element from before the fill is gone");
        assertEquals(2, first.get(0).output().image());
        assertEquals(3, first.get(1).output().image());
        var secondIds = new AtomicLong(20);
        var second = VanillaPostExecutor.resolvePassesInto(reused, specs, supplied(10, outline),
                (width, height) -> fail("outline must never use the game image"), false,
                (width, height) -> target(secondIds.getAndIncrement()));
        assertSame(reused, second);
        assertEquals(3, second.size());
        assertEquals(20, second.get(0).output().image(), "the second fill carries no first-fill scratch");
        assertEquals(21, second.get(1).output().image());
        assertSame(outline, second.getFirst().inputs()[0]);
        assertSame(second.get(0).output(), second.get(1).inputs()[0]);
        assertSame(second.get(1).output(), second.get(2).inputs()[0]);
        assertSame(outline, second.getLast().output());
        var freshIds = new AtomicLong(20);
        var fresh = VanillaPostExecutor.resolvePasses(specs, supplied(10, outline),
                (width, height) -> fail("outline must never use the game image"), false,
                (width, height) -> target(freshIds.getAndIncrement()));
        assertEquals(fresh.size(), second.size());
        for (int i = 0; i < fresh.size(); i++) {
            assertSame(fresh.get(i).spec(), second.get(i).spec());
            assertEquals(fresh.get(i).output(), second.get(i).output());
            assertArrayEquals(fresh.get(i).inputs(), second.get(i).inputs());
        }
    }

    @Test
    void unsuppliedInputRefusesBeforeAllocatingScratch() {
        var specs = List.of(pass("entity_outline", 10, 11));
        var refusal = assertThrows(VanillaPostExecutor.Unsupported.class,
                () -> VanillaPostExecutor.resolvePasses(specs, new Int2ObjectOpenHashMap<>(), (width, height) -> fail(), false,
                        (width, height) -> fail()));
        assertEquals("unsupplied framebuffer input 10", refusal.getMessage());
    }

    @Test
    void nonBundledGroupsDoNotIncrementVanillaLosses() {
        var coordinator = new FrameCoordinator(null, null);
        var specs = List.of(pass("modded_post", 10, 11));
        assertFalse(FrameCoordinator.isBundledVanillaPostChain(specs));
        assertEquals(FrameCoordinator.VanillaPostOutcome.REFUSED_UNSUPPORTED, coordinator.runVanillaPostChain(specs));
        assertEquals(0, coordinator.postChainUnsupportedRefusals());
    }

    @Test
    void theEntityOutlineChainIsABundledCategoryATarget() {
        var specs = List.of(pass("entity_outline", 10, 11), pass("blur", 11, 12), pass("blit", 12, 10));
        assertTrue(FrameCoordinator.isBundledVanillaPostChain(specs),
                "the outline group's three programs are all in the bundled set");
    }

    @Test
    void aBundledChainRefusedAtPreflightIsCountedWithItsReason() {
        var coordinator = new FrameCoordinator(null, null);
        var specs = List.of(pass("entity_outline", 10, 11), pass("blur", 11, 12), pass("blit", 12, 10));
        assertEquals(FrameCoordinator.VanillaPostOutcome.REFUSED_UNSUPPORTED,
                coordinator.runVanillaPostChain(specs),
                "no recording frame: the chain is refused, never silently left to GL");
        assertEquals(1, coordinator.postChainUnsupportedRefusals());
        assertNotNull(coordinator.lastVanillaPostRefusalReason(),
                "the refusal carries the reason the boundary prints");
    }

    @Test
    void aBoundaryRefusalIsCountedLikeAPreflightRefusal() {
        var coordinator = new FrameCoordinator(null, null);
        assertEquals(FrameCoordinator.VanillaPostOutcome.REFUSED_UNSUPPORTED,
                coordinator.refuseVanillaPostChain("pass-not-collected"));
        assertEquals(1, coordinator.postChainUnsupportedRefusals());
        assertEquals("pass-not-collected", coordinator.lastVanillaPostRefusalReason());
        coordinator.refuseVanillaPostChain("input-without-texture");
        assertEquals(2, coordinator.postChainUnsupportedRefusals());
        assertEquals("input-without-texture", coordinator.lastVanillaPostRefusalReason());
    }

    @Test
    void everyBundledProgramClassifiesAndAnyForeignProgramPoisonsTheGroup() {
        String[] bundled = {"invert", "blit", "blur", "bits", "entity_outline", "color_convolve", "spider"};
        for (String program : bundled) {
            assertTrue(FrameCoordinator.isBundledVanillaPostChain(List.of(pass(program, 10, 11))), program);
            assertFalse(FrameCoordinator.isBundledVanillaPostChain(
                    List.of(pass(program, 10, 11), pass("modded_post", 11, 12))), program + " + foreign");
        }
        assertFalse(FrameCoordinator.isBundledVanillaPostChain(null));
        assertFalse(FrameCoordinator.isBundledVanillaPostChain(List.of()));
        assertFalse(FrameCoordinator.isBundledVanillaPostChain(
                java.util.Arrays.asList(pass("blur", 10, 11), null)));
    }

    @Test
    void chainProgramsSignatureNamesEveryPassAndItsClassification() {
        assertEquals("blur:bundled, modded_post:foreign",
                FrameCoordinator.chainProgramsSignature(
                        List.of(pass("blur", 10, 11), pass("modded_post", 11, 12))));
        assertEquals("entity_outline:bundled, blur:bundled, blit:bundled",
                FrameCoordinator.chainProgramsSignature(List.of(pass("entity_outline", 10, 11),
                        pass("blur", 11, 12), pass("blit", 12, 10))));
        assertEquals(":foreign", FrameCoordinator.chainProgramsSignature(List.of(pass("", 10, 11))),
                "an empty program name (null filename reduction) is foreign, the K36-C seat");
        assertEquals("", FrameCoordinator.chainProgramsSignature(List.of()));
        assertEquals("", FrameCoordinator.chainProgramsSignature(null));
    }

    @Test
    void repeatedBoundaryRefusalsAccumulateAndKeepTheLatestReason() {
        var coordinator = new FrameCoordinator(null, null);
        for (int i = 1; i <= 3; i++) {
            assertEquals(FrameCoordinator.VanillaPostOutcome.REFUSED_UNSUPPORTED,
                    coordinator.refuseVanillaPostChain("reason-" + i));
            assertEquals(i, coordinator.postChainUnsupportedRefusals());
            assertEquals("reason-" + i, coordinator.lastVanillaPostRefusalReason());
        }
    }

    /** Structural shape contract: the mixin boundary itself. */
    @Test
    void theMixinCallsTheCoordinatorEntrancesNotTheRetiredChain() throws IOException {
        String mixin = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ShaderGroupMixin.java"));
        assertTrue(mixin.contains("coordinator.runVanillaPostChain(passes)"),
                "the chain runs through the frame coordinator's entrance (ruling 5.2)");
        assertTrue(mixin.contains("FrameCoordinator.isBundledVanillaPostChain(passes)"),
                "the category B gate is the bundled-set check, decided before any run");
        assertTrue(mixin.contains("FACET_CHAIN_PROGRAMS"),
                "the K36 instrument prints the program set at the non-vanilla-program gate");
        assertTrue(mixin.contains("FrameCoordinator.chainProgramsSignature(passes)"),
                "the K36 line is built from the collected passes through the coordinator");
        assertTrue(mixin.contains("coordinator.refuseVanillaPostChain("),
                "boundary refusals are counted through the coordinator");
        assertFalse(mixin.contains("VulkanPostChain"),
                "the retired chain shape is gone from the mixin");
        assertFalse(mixin.contains("facet$postChainRun"),
                "no monolith delegator remains on the chain path");
        assertFalse(mixin.contains("facet$postChainAvailable"),
                "the old availability gate is gone; preflight refusal is the coordinator's");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    private static Int2ObjectOpenHashMap<VanillaPostExecutor.Target> supplied(
            int id, VanillaPostExecutor.Target target) {
        var supplied = new Int2ObjectOpenHashMap<VanillaPostExecutor.Target>();
        supplied.put(id, target);
        return supplied;
    }

    private static VanillaPostExecutor.Target target(long image) {
        return new VanillaPostExecutor.Target(image, image, 16, 16, RGBA8_UNORM, VK_IMAGE_LAYOUT_GENERAL);
    }

    private static VanillaPostPassSpec pass(String program, int input, int output) {
        return new VanillaPostPassSpec(program, input, 16, 16, output, 16, 16, false, false,
                new int[0], new int[0], new int[0], new float[21], 84,
                new String[] {"ProjMat", "InSize", "OutSize", "Time"}, new int[] {0, 64, 72, 80},
                20, 10, 16, 16);
    }
}
