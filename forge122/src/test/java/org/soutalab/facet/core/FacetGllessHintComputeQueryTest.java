package org.soutalab.facet.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.GlComputeLimits;

import java.lang.reflect.Field;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The GL-less hint's indexed integer writers, against the fp2 crash shape: a mod's
 * {@code glGetIntegeri_v(GL_MAX_COMPUTE_WORK_GROUP_SIZE, i)} used to be rewritten to a
 * scalar answer with the index dropped, and the word written back was the router's
 * untracked sentinel {@link Integer#MIN_VALUE} - which fp2's WorkGroupSize validation
 * rejected in preInit (FP2-SOFTCACHE-LEG-VERDICTS-2026-11-30). These tests pin the
 * writers' contract: the index reaches the answer, published device limits are what is
 * written, and the sentinel never reaches a caller's buffer.
 */
class FacetGllessHintComputeQueryTest {

    private static final int WORK_GROUP_COUNT = 0x91BE;
    private static final int WORK_GROUP_SIZE = 0x91BF;
    private static final int WORK_GROUP_INVOCATIONS = 0x90EB;

    private Object previousEntry;

    /** The scalar router answers through the installed capture entry, as it does in the game. */
    @BeforeEach
    void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        previousEntry = installed.get(null);
        installed.set(null, ctor.newInstance());
    }

    @AfterEach
    void unpublish() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previousEntry);
        Field snapshot = GlComputeLimits.class.getDeclaredField("snapshot");
        snapshot.setAccessible(true);
        snapshot.set(null, null);
    }

    private static void publishSynthetic() {
        GlComputeLimits.publish(
                new int[]{11, 22, 33},
                new int[]{256, 128, 64},
                512, 49152, 14, 96, 32, 24);
    }

    @Test
    void indexedWriterHonoursTheIndex() {
        publishSynthetic();
        IntBuffer out = MemoryUtil.memAllocInt(1);
        try {
            long address = MemoryUtil.memAddress(out);
            FacetGllessHint.glGetIntegerIndexed(WORK_GROUP_SIZE, 0, address);
            assertEquals(256, out.get(0));
            FacetGllessHint.glGetIntegerIndexed(WORK_GROUP_SIZE, 1, address);
            assertEquals(128, out.get(0));
            FacetGllessHint.glGetIntegerIndexed(WORK_GROUP_SIZE, 2, address);
            assertEquals(64, out.get(0), "fp2's third component - the index must survive the rewrite");
            FacetGllessHint.glGetIntegerIndexed(WORK_GROUP_COUNT, 1, address);
            assertEquals(22, out.get(0));
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void indexedWriterAnswersTheFloorUnpublished() {
        IntBuffer out = MemoryUtil.memAllocInt(1);
        try {
            FacetGllessHint.glGetIntegerIndexed(WORK_GROUP_SIZE, 0, MemoryUtil.memAddress(out));
            assertEquals(128, out.get(0),
                    "no device published yet: the Vulkan required minimum, a value every device meets");
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void writersNeverLeakTheSentinel() {
        publishSynthetic();
        IntBuffer ints = MemoryUtil.memAllocInt(1);
        LongBuffer longs = MemoryUtil.memAllocLong(1);
        try {
            FacetGllessHint.glGetIntegerIndexed(0x9999, 0, MemoryUtil.memAddress(ints));
            assertEquals(0, ints.get(0), "an untracked pname settles to 0, never Integer.MIN_VALUE");
            FacetGllessHint.glGetInteger64(0x9999, MemoryUtil.memAddress(longs));
            assertEquals(0L, longs.get(0));
            FacetGllessHint.glGetInteger64Indexed(0x9999, 0, MemoryUtil.memAddress(longs));
            assertEquals(0L, longs.get(0));
        } finally {
            MemoryUtil.memFree(ints);
            MemoryUtil.memFree(longs);
        }
    }

    @Test
    void int64FormsWidenTheRealAnswer() {
        publishSynthetic();
        LongBuffer out = MemoryUtil.memAllocLong(1);
        try {
            long address = MemoryUtil.memAddress(out);
            FacetGllessHint.glGetInteger64(WORK_GROUP_INVOCATIONS, address);
            assertEquals(512L, out.get(0));
            FacetGllessHint.glGetInteger64Indexed(WORK_GROUP_COUNT, 2, address);
            assertEquals(33L, out.get(0));
            FacetGllessHint.glGetInteger64Indexed(WORK_GROUP_SIZE, 0, address);
            assertEquals(256L, out.get(0));
        } finally {
            MemoryUtil.memFree(out);
        }
    }
}
