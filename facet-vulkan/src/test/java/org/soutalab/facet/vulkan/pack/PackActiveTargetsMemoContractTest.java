package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Device-free contracts for the #6820 pack target-wrapper memos and the
 * fullscreen-chain state-snapshot reuse:
 *
 * <ul>
 *   <li>{@code PackAttachments.activeTargets} returns the memoized wrapper
 *       when the assembled value is unchanged, while still consuming the
 *       per-target clear arm and re-marking mip dirtiness exactly once per
 *       call, and never serves a stale wrapper after a view, flip, active-set
 *       or extent change.</li>
 *   <li>{@code optimizeFullscreenColorTargets} /
 *       {@code optimizeSwapchainColorTargets} reuse their rewritten wrappers
 *       for equal inputs and rebuild on any view/flag/shape change; their
 *       memos freeze caller-supplied name lists so mutating a list cannot
 *       move or stale a key.</li>
 *   <li>{@code PackAttachments.captureStateSnapshot(StateSnapshot)} and
 *       {@code capturePostState} reuse an identical snapshot, share the one
 *       entry snapshot when recording mutated nothing, and produce a distinct
 *       exact post snapshot when state changed (the chain-cache miss path).
 *       The per-slot fallback-note list is refilled in place without sharing
 *       the capture scratch.</li>
 * </ul>
 */
class PackActiveTargetsMemoContractTest {

    private static final int COLOR_FORMAT = 37;
    private static final int DEPTH_FORMAT = 126;

    // ------------------------------------------------------------ activeTargets

    @Test
    void activeTargetsMemoReusesEqualWrapperAndTracksClearArm() throws Exception {
        PackAttachments attachments = TestInstances.allocate(PackAttachments.class);
        Map<String, Object> targets = new LinkedHashMap<>();
        TargetHandle color = addColorTarget(attachments, targets,
                "colortex0", COLOR_FORMAT, 111L, 64, 48);
        installTargets(attachments, targets);

        List<String> outputs = List.of("colortex0");
        ActiveRenderTargets clear = attachments.activeTargets(outputs, true);
        ActiveRenderTargets load = attachments.activeTargets(outputs, true);
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                clear.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD,
                load.colorAttachments().get(0).loadOp(),
                "the first build consumes the clear arm");
        assertNotSame(clear, load);

        // Returning to the same (re-armed) state serves the original wrapper.
        color.image.clearArmed = true;
        assertSame(clear, attachments.activeTargets(outputs, true),
                "an equal assembled value reuses the memoized wrapper");

        // Rebind (view generation) invalidates the memoized wrapper.
        color.image.view = 222L;
        color.image.clearArmed = true;
        ActiveRenderTargets rebound = attachments.activeTargets(outputs, true);
        assertNotSame(clear, rebound);
        assertEquals(222L, rebound.colorAttachments().get(0).imageViewHandle());

        // Extent change with the same view invalidates too.
        setField(color.target, "width", 80);
        color.image.clearArmed = true;
        ActiveRenderTargets resized = attachments.activeTargets(outputs, true);
        assertNotSame(rebound, resized);
        assertEquals(80, resized.width());
    }

    @Test
    void activeTargetsMemoTracksFlipAndActiveColorShapeWithoutStaleWrapper() throws Exception {
        PackAttachments attachments = TestInstances.allocate(PackAttachments.class);
        Map<String, Object> targets = new LinkedHashMap<>();
        TargetHandle pingPong = addTarget(attachments, targets, "colortex0", COLOR_FORMAT,
                true, 32, 16, 10L, 20L);
        TargetHandle second = addTarget(attachments, targets, "colortex1", COLOR_FORMAT,
                false, 32, 16, 30L);
        installTargets(attachments, targets);

        List<String> outputs = List.of("colortex0", "colortex1");
        // Skipping colortex1 leaves its clear arm untouched.
        ActiveRenderTargets opaque = attachments.activeTargets(
                outputs, true, List.of(), List.of("colortex0"));
        assertSame(PackAttachments.NULL_COLOR_VIEW, opaque.colorAttachments().get(1));
        assertTrue(second.image.clearArmed,
                "a skipped colour slot must keep its clear armed");
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                opaque.colorAttachments().get(0).loadOp());

        // The alternate side of the ping-pong target is selected by flipTargets.
        pingPong.image.clearArmed = true;
        second.image.clearArmed = true;
        ActiveRenderTargets alternate = attachments.activeTargets(
                outputs, false, List.of("colortex0"), List.of("colortex0", "colortex1"));
        assertEquals(20L, alternate.colorAttachments().get(0).imageViewHandle());
        // The active-set change now writes colortex1 (its arm was preserved).
        assertEquals(ActiveRenderTargets.LoadOp.LOAD,
                alternate.colorAttachments().get(1).loadOp());

        // Flipping the read side selects the other image; never the stale one.
        setField(pingPong.target, "readIndex", 1);
        pingPong.image.clearArmed = false;
        ActiveRenderTargets flipped = attachments.activeTargets(
                outputs, false, List.of(), List.of("colortex0", "colortex1"));
        assertEquals(20L, flipped.colorAttachments().get(0).imageViewHandle(),
                "read side 1 exposes the second image after the flip");
    }

    // ------------------------------------------------------ optimizer memos

    @Test
    void fullscreenOptimizerMemoReusesAndInvalidatesAndFreezesKeys() {
        ActiveRenderTargets.RenderTargetView view = colorView(
                0x5151L, COLOR_FORMAT, ActiveRenderTargets.LoadOp.LOAD);
        ActiveRenderTargets input = new ActiveRenderTargets(List.of(view), null, 320, 180);
        List<String> outputs = List.of("colortex0");

        ActiveRenderTargets first = PackFrameExecutor.optimizeFullscreenColorTargets(
                input, outputs, List.of(), null, true, false, -1, List.of());
        assertSame(first, PackFrameExecutor.optimizeFullscreenColorTargets(
                        input, outputs, List.of(), null, true, false, -1, List.of()),
                "equal optimizer inputs share the rewritten wrapper");

        ActiveRenderTargets otherView = PackFrameExecutor.optimizeFullscreenColorTargets(
                new ActiveRenderTargets(List.of(colorView(
                        0x5152L, COLOR_FORMAT, ActiveRenderTargets.LoadOp.LOAD)),
                        null, 320, 180),
                outputs, List.of(), null, true, false, -1, List.of());
        assertNotSame(first, otherView);
        assertEquals(0x5152L, otherView.colorAttachments().get(0).imageViewHandle());

        ActiveRenderTargets dead = PackFrameExecutor.optimizeFullscreenColorTargets(
                input, outputs, List.of(), null, true, false, -1, List.of("colortex0"));
        assertNotSame(first, dead);
        assertSame(PackAttachments.NULL_COLOR_VIEW, dead.colorAttachments().get(0));
        assertSame(PackAttachments.NULL_COLOR_VIEW,
                PackFrameExecutor.optimizeFullscreenColorTargets(
                        input, outputs, List.of(), null, true, false, -1,
                        List.of("colortex0")).colorAttachments().get(0));

        // A caller mutating a stored key list must miss, not hit a stale result.
        List<String> mutableDead = new ArrayList<>(List.of("colortex0"));
        ActiveRenderTargets firstDead = PackFrameExecutor.optimizeFullscreenColorTargets(
                input, outputs, List.of(), null, false, false, -1, mutableDead);
        assertSame(PackAttachments.NULL_COLOR_VIEW, firstDead.colorAttachments().get(0));
        mutableDead.clear();
        ActiveRenderTargets noDead = PackFrameExecutor.optimizeFullscreenColorTargets(
                input, outputs, List.of(), null, false, false, -1, mutableDead);
        assertSame(input, noDead,
                "clearing the caller's dead list must not return the prior dead result");
    }

    @Test
    void swapchainOptimizerMemoReusesAndInvalidates() {
        ActiveRenderTargets.RenderTargetView color = colorView(
                0x5251L, COLOR_FORMAT, ActiveRenderTargets.LoadOp.LOAD);
        ActiveRenderTargets.RenderTargetView depth = colorView(
                0x5252L, DEPTH_FORMAT, ActiveRenderTargets.LoadOp.LOAD);
        ActiveRenderTargets swapchain = new ActiveRenderTargets(List.of(color), depth, 320, 180);

        ActiveRenderTargets first = PackFrameExecutor.optimizeSwapchainColorTargets(
                swapchain, null, true, false);
        ActiveRenderTargets second = PackFrameExecutor.optimizeSwapchainColorTargets(
                swapchain, null, true, false);
        assertSame(first, second);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                first.colorAttachments().get(0).loadOp());

        ActiveRenderTargets other = PackFrameExecutor.optimizeSwapchainColorTargets(
                new ActiveRenderTargets(
                        List.of(colorView(0x5253L, COLOR_FORMAT,
                                ActiveRenderTargets.LoadOp.LOAD)),
                        depth, 320, 180),
                null, true, false);
        assertNotSame(first, other);
        assertEquals(0x5253L, other.colorAttachments().get(0).imageViewHandle());

        // No rewrite still returns the caller's own input instance.
        ActiveRenderTargets noRewrite = PackFrameExecutor.optimizeSwapchainColorTargets(
                swapchain, null, false, false);
        assertSame(swapchain, noRewrite);
    }

    // ---------------------------------------------- state snapshots and chain miss

    @Test
    void chainMissReusesIdenticalSnapshotsAndCapturesDistinctPostState() throws Exception {
        PackAttachments attachments = TestInstances.allocate(PackAttachments.class);
        Map<String, Object> targets = new LinkedHashMap<>();
        TargetHandle color = addTarget(attachments, targets, "colortex0", COLOR_FORMAT,
                true, 32, 16, 10L, 20L);
        setField(attachments, "targets", targets);
        Object targetArray = java.lang.reflect.Array.newInstance(
                color.target.getClass(), 1);
        java.lang.reflect.Array.set(targetArray, 0, color.target);
        setField(attachments, "distinctTargets", targetArray);
        setField(attachments, "pingPongState", new PackAttachments.PingPongState());
        setField(attachments, "halfResPool", new Long2ObjectLinkedOpenHashMap<>());

        PackAttachments.HalfResScratch scratch = new PackAttachments.HalfResScratch(COLOR_FORMAT, 16, 8);
        scratch.layout = 0x55;
        @SuppressWarnings("unchecked")
        Long2ObjectLinkedOpenHashMap<PackAttachments.HalfResScratch> pool =
                (Long2ObjectLinkedOpenHashMap<PackAttachments.HalfResScratch>)
                        getField(attachments, "halfResPool");
        pool.put(0x100L, scratch);

        PackAttachments.StateSnapshot entry = attachments.captureStateSnapshot();
        assertSame(entry, attachments.captureStateSnapshot(entry),
                "identical live state reuses the previous snapshot");
        assertSame(entry, attachments.capturePostState(entry, null),
                "a chain recording that mutates nothing shares the entry snapshot");

        // Recording a chain mutates the tracked image/ping-pong/half-res state.
        color.image.layout = 2;
        color.image.clearArmed = false;
        color.image.mipDirty = true;
        setField(color.target, "readIndex", 1);
        scratch.layout = 0x66;
        PackAttachments.StateSnapshot post = attachments.capturePostState(entry, null);
        assertNotSame(entry, post);
        assertTrue(attachments.matchesStateSnapshot(post));
        assertFalse(attachments.matchesStateSnapshot(entry),
                "the pre-recording entry snapshot no longer matches the mutated state");

        // Applying the post snapshot reproduces the recorded state exactly.
        attachments.applyStateSnapshot(entry);
        assertTrue(attachments.matchesStateSnapshot(entry));
        attachments.applyStateSnapshot(post);
        assertTrue(attachments.matchesStateSnapshot(post));
        assertEquals(1, getField(color.target, "readIndex"));
        assertEquals(2, color.image.layout);
        assertFalse(color.image.clearArmed);
        assertTrue(color.image.mipDirty);
        assertEquals(0x66, scratch.layout);

        // A later miss with the same post state reuses that post snapshot.
        assertSame(post, attachments.capturePostState(entry, post));
    }

    @Test
    void fallbackNoteListIsRefilledInPlaceAndNeverSharesTheCaptureScratch() throws Exception {
        PackFrameExecutor executor = TestInstances.allocate(PackFrameExecutor.class);
        List<PackTextures.FallbackReason> scratch = new ArrayList<>();
        setField(executor, "fallbackCaptureScratch", scratch);
        scratch.add(PackTextures.FallbackReason.NULL_SUPPLY);
        scratch.add(PackTextures.FallbackReason.NAME_UNRESOLVED);

        Method reuse = PackFrameExecutor.class.getDeclaredMethod(
                "reuseFallbackNotes", List.class);
        reuse.setAccessible(true);
        List<PackTextures.FallbackReason> slotNotes = new ArrayList<>(
                List.of(PackTextures.FallbackReason.OTHER));
        @SuppressWarnings("unchecked")
        List<PackTextures.FallbackReason> first =
                (List<PackTextures.FallbackReason>) reuse.invoke(executor, slotNotes);
        assertNotSame(scratch, first, "the retained list is never the capture scratch");
        assertEquals(List.of(PackTextures.FallbackReason.NULL_SUPPLY,
                PackTextures.FallbackReason.NAME_UNRESOLVED), first);

        scratch.clear();
        scratch.add(PackTextures.FallbackReason.OTHER);
        @SuppressWarnings("unchecked")
        List<PackTextures.FallbackReason> second =
                (List<PackTextures.FallbackReason>) reuse.invoke(executor, first);
        assertSame(first, second, "an existing slot list is cleared and refilled in place");
        assertEquals(List.of(PackTextures.FallbackReason.OTHER), second);
        assertEquals(List.of(PackTextures.FallbackReason.OTHER), scratch);
    }

    @Test
    void chainMissWiringCapturesEntryOnceAndReusesPostState() throws Exception {
        java.nio.file.Path path = java.nio.file.Path.of(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        if (!java.nio.file.Files.exists(path)) {
            path = java.nio.file.Path.of(
                    "../facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        }
        String source = java.nio.file.Files.readString(path);
        int start = source.indexOf("private VkCommandBuffer tryReplayOrRecordFullscreenChain(");
        assertTrue(start >= 0, "chain-cache miss method exists");
        int open = source.indexOf('{', start);
        int depth = 0;
        int end = -1;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    end = i + 1;
                    break;
                }
            }
        }
        assertTrue(end > open, "chain-cache miss method body balanced");
        String body = source.substring(start, end);
        assertTrue(body.contains("attachments.captureStateSnapshot(previousEntryState)"),
                "the miss path captures the entry snapshot through the reuse seat");
        assertTrue(body.contains("attachments.capturePostState(entryState, previousPostState)"),
                "the post snapshot shares the entry snapshot or reuses the prior post state");
        assertFalse(body.contains("attachments.captureStateSnapshot()"),
                "the miss path no longer allocates an unconditional second snapshot");
    }

    // ------------------------------------------------------------ reflection helpers

    private static ActiveRenderTargets.RenderTargetView colorView(
            long handle, int format, ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, format, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    private static final class TargetHandle {
        final Object target;
        final PackAttachments.TargetImage image;

        TargetHandle(Object target, PackAttachments.TargetImage image) {
            this.target = target;
            this.image = image;
        }
    }

    private static TargetHandle addColorTarget(
            PackAttachments attachments, Map<String, Object> targets, String name,
            int format, long view, int width, int height) throws Exception {
        return addTarget(attachments, targets, name, format, false, width, height, view);
    }

    private static TargetHandle addTarget(
            PackAttachments attachments, Map<String, Object> targets, String name,
            int format, boolean pingPong, int width, int height, long... views) throws Exception {
        Class<?> targetClass = Class.forName(
                "org.soutalab.facet.vulkan.pack.PackAttachments$Target");
        Object target = TestInstances.allocate(targetClass);
        PackExecutionPlan.RenderTargetSpec spec = new PackExecutionPlan.RenderTargetSpec(
                name, PackExecutionPlan.RenderTargetSpec.Kind.COLOR_TEXTURE,
                format, 1.0f, pingPong, new float[4], true, false,
                1.0f, 0, 0, false, false, true);
        PackAttachments.TargetImage[] images = new PackAttachments.TargetImage[views.length];
        for (int i = 0; i < views.length; i++) {
            PackAttachments.TargetImage image = new PackAttachments.TargetImage();
            image.view = views[i];
            image.clearArmed = true;
            images[i] = image;
        }
        setField(target, "spec", spec);
        setField(target, "images", images);
        setField(target, "pingPongBit", pingPong ? 0 : -1);
        setField(target, "readIndex", 0);
        setField(target, "width", width);
        setField(target, "height", height);
        setField(target, "mipLevels", 1);
        targets.put(name, target);
        return new TargetHandle(target, images[0]);
    }

    private static void installTargets(PackAttachments attachments,
                                       Map<String, Object> targets) throws Exception {
        setField(attachments, "targets", targets);
        setField(attachments, "viewWidth", 320);
        setField(attachments, "viewHeight", 180);
        setField(attachments, "activeTargetsScratch",
                new ActiveRenderTargets.RenderTargetView[0]);
        setField(attachments, "activeTargetsMemo", new PackAttachments.ActiveTargetsMemo());
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
