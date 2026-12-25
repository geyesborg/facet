package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.RenderTargetRegistry.NamedTargetSpec;
import org.soutalab.facet.vulkan.RenderTargetRegistry.NamedTargetState;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetClearPolicy;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetFormatClass;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetSizing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

/**
 * Perf seat 85 under #1822: the named-target layout/cleared recording tables are keyed by the
 * primitive command-buffer handle instead of boxing it. A recording map is never stored null, so
 * recorded/absent, commit, abandon and begin-on-the-same-handle must answer exactly as the boxed
 * tables did - including at a pointer-sized handle far past the Long cache and at handle 0.
 */
class RenderTargetRegistryNamedRecordingPrimitiveTableContractTest {

    /** Pointer-shaped handle, far past the Long cache the boxed table allocated against. */
    private static final long CB = 0x7F00_1234_5000L;
    private static final long CB_OTHER = 0x7F00_1234_6000L;

    private static RenderTargetRegistry registryWithAllocatedTarget() {
        RenderTargetRegistry registry = new RenderTargetRegistry();
        registry.declareNamedTarget(NamedTargetSpec.color(
                "scene_color", TargetFormatClass.RGBA8_UNORM, TargetSizing.scaled(1.0f),
                TargetClearPolicy.CLEAR_ON_CREATE));
        registry.noteNamedTargetAllocated("scene_color", 101L, 201L, 301L, 64, 64,
                VK_IMAGE_LAYOUT_UNDEFINED);
        return registry;
    }

    private static NamedTargetState state(RenderTargetRegistry registry) {
        NamedTargetState state = registry.namedTargetState("scene_color");
        assertNotNull(state);
        return state;
    }

    @Test
    void recordingTablesArePrimitiveKeyed() throws Exception {
        assertEquals(Long2ObjectOpenHashMap.class,
                RenderTargetRegistry.class.getDeclaredField("namedLayoutRecordings").getType());
        assertEquals(Long2ObjectOpenHashMap.class,
                RenderTargetRegistry.class.getDeclaredField("namedClearedRecordings").getType());
    }

    @Test
    void recordedLayoutAndClearCommitAtAPointerSizedHandle() {
        RenderTargetRegistry registry = registryWithAllocatedTarget();
        registry.beginNamedTargetLayoutRecording(CB);
        registry.noteNamedTargetLayout(CB, "scene_color", VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        registry.noteNamedTargetCleared(CB, "scene_color", 41L);

        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).layout());
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, state(registry).recordedLayout());
        assertEquals(-1L, state(registry).clearedFrame());
        assertEquals(41L, state(registry).recordedClearedFrame());

        // A commit naming another buffer settles nothing recorded into this one.
        registry.commitNamedTargetLayoutRecording(CB_OTHER);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).layout());
        assertEquals(-1L, state(registry).clearedFrame());

        registry.commitNamedTargetLayoutRecording(CB);
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, state(registry).layout());
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, state(registry).recordedLayout());
        assertEquals(41L, state(registry).clearedFrame());
        assertEquals(41L, state(registry).recordedClearedFrame());
    }

    @Test
    void abandonAndRebeginDropTheRecording() {
        RenderTargetRegistry registry = registryWithAllocatedTarget();
        registry.beginNamedTargetLayoutRecording(CB);
        registry.noteNamedTargetLayout(CB, "scene_color", VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        registry.noteNamedTargetCleared(CB, "scene_color", 41L);
        registry.abandonNamedTargetLayoutRecording(CB);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).layout());
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).recordedLayout());
        assertEquals(-1L, state(registry).clearedFrame());
        assertEquals(-1L, state(registry).recordedClearedFrame());

        // Opening a new recording on the same handle drops the previous one's notes.
        registry.beginNamedTargetLayoutRecording(CB);
        registry.noteNamedTargetLayout(CB, "scene_color", VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        registry.noteNamedTargetCleared(CB, "scene_color", 42L);
        registry.beginNamedTargetLayoutRecording(CB);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).recordedLayout());
        assertEquals(-1L, state(registry).recordedClearedFrame());
        registry.commitNamedTargetLayoutRecording(CB);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).layout());
        assertEquals(-1L, state(registry).clearedFrame());
    }

    @Test
    void zeroHandleAndUndeclaredNameBehaveAsBefore() {
        RenderTargetRegistry registry = registryWithAllocatedTarget();
        // Notes naming an undeclared target create no recording and move nothing.
        registry.noteNamedTargetLayout(CB, "undeclared", VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        registry.noteNamedTargetCleared(CB, "undeclared", 41L);
        registry.commitNamedTargetLayoutRecording(CB);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, state(registry).layout());
        assertEquals(-1L, state(registry).clearedFrame());

        // Handle 0 was a legal boxed key and stays a legal primitive one.
        registry.beginNamedTargetLayoutRecording(0L);
        registry.noteNamedTargetLayout(0L, "scene_color", VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        registry.noteNamedTargetCleared(0L, "scene_color", 43L);
        registry.commitNamedTargetLayoutRecording(0L);
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, state(registry).layout());
        assertEquals(43L, state(registry).clearedFrame());
    }
}
