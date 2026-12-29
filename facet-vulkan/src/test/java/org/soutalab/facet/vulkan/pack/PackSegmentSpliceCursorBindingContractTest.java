package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.facet.vulkan.TestInstances;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Binding contract for {@link PackSegmentSpliceCursor}: the segment table and
 * builder a frame is bound with are validated before any cursor state moves.
 * A refused rebind (null/empty table, a null segment, a null builder) must
 * leave the previous frame's binding usable, a null current command must be
 * refused before the current primary is ended or the builder touched, and a
 * splice before any frame was bound names that instead of a bare
 * NullPointerException. Each test owns its cursor; no process-wide state.
 */
class PackSegmentSpliceCursorBindingContractTest {

    private static VkCommandBuffer dummy(long handle) throws Exception {
        VkDevice device = TestInstances.allocate(VkDevice.class);
        return new VkCommandBuffer(handle, device);
    }

    private static final class RecordingOps implements PackSegmentSpliceCursor.SegmentOps {
        final List<String> events = new ArrayList<>();

        @Override
        public void endPrimary(VkCommandBuffer cmd) {
            events.add("end:" + (cmd == null ? "null" : cmd.address()));
        }

        @Override
        public void beginPrimary(VkCommandBuffer cmd) {
            events.add("begin:" + (cmd == null ? "null" : cmd.address()));
        }
    }

    @Test
    void nullOpsRefusedAtConstruction() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new PackSegmentSpliceCursor(null));
        assertTrue(e.getMessage().contains("ops"), e.getMessage());
    }

    @Test
    void refusedRebindLeavesPreviousBindingIntact() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer seg0 = dummy(10L);
        VkCommandBuffer seg1 = dummy(11L);
        VkCommandBuffer cached = dummy(99L);
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(5L, 0);
        cursor.beginFrame(new VkCommandBuffer[]{seg0, seg1}, builder);

        assertThrows(NullPointerException.class, () -> cursor.beginFrame(null, builder));
        assertThrows(NullPointerException.class,
                () -> cursor.beginFrame(new VkCommandBuffer[]{seg0}, null));
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> cursor.beginFrame(new VkCommandBuffer[0], builder));
        assertTrue(empty.getMessage().contains("segments"), empty.getMessage());
        IllegalArgumentException hole = assertThrows(IllegalArgumentException.class,
                () -> cursor.beginFrame(new VkCommandBuffer[]{seg0, null}, builder));
        assertTrue(hole.getMessage().contains("segments[1]"), hole.getMessage());

        // The previous binding never moved: still on seg0, and its splice
        // still ends seg0, appends to the original builder, begins seg1.
        assertSame(seg0, cursor.active());
        assertEquals(List.of(), ops.events);
        assertSame(seg1, cursor.spliceExternalPrimary(seg0, cached));
        assertEquals(List.of("end:10", "begin:11"), ops.events);
        assertEquals(List.of(seg0, cached), builder.build().primaryBuffers());
    }

    @Test
    void nullCurrentCommandRefusedBeforeAnyStateMoves() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer seg0 = dummy(20L);
        VkCommandBuffer seg1 = dummy(21L);
        VkCommandBuffer cached = dummy(98L);
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(6L, 0);
        cursor.beginFrame(new VkCommandBuffer[]{seg0, seg1}, builder);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> cursor.spliceExternalPrimary(null, cached));
        assertTrue(e.getMessage().contains("currentCmd"), e.getMessage());
        assertEquals(List.of(), ops.events);
        assertSame(seg0, cursor.active());

        // The refused splice consumed nothing: the valid splice still works.
        assertSame(seg1, cursor.spliceExternalPrimary(seg0, cached));
        assertEquals(List.of("end:20", "begin:21"), ops.events);
        assertEquals(List.of(seg0, cached), builder.build().primaryBuffers());
    }

    @Test
    void spliceBeforeBeginFrameNamesTheMissingBinding() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer current = dummy(30L);
        VkCommandBuffer cached = dummy(97L);

        // A null cached primary stays the side-effect-free null it always was.
        assertNull(cursor.spliceExternalPrimary(current, null));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> cursor.spliceExternalPrimary(current, cached));
        assertTrue(e.getMessage().contains("beginFrame"), e.getMessage());
        assertEquals(List.of(), ops.events);
        assertNull(cursor.active());
    }

    @Test
    void singleSegmentFrameBindsAndExhaustsCleanly() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer seg0 = dummy(40L);
        VkCommandBuffer cached = dummy(96L);
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(7L, 0);

        cursor.beginFrame(new VkCommandBuffer[]{seg0}, builder);
        assertSame(seg0, cursor.active());
        assertNull(cursor.spliceExternalPrimary(seg0, cached));
        assertEquals(List.of(), ops.events);
        assertEquals(0, builder.build().spliceCount());
    }
}
