package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;

import java.lang.reflect.Field;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The compute-limit answers, checked without a GPU. The family fp2 probes in preInit -
 * GL_MAX_COMPUTE_WORK_GROUP_COUNT (0x91BE), GL_MAX_COMPUTE_WORK_GROUP_SIZE (0x91BF),
 * GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS (0x90EB) - used to reach the capture router's
 * untracked sentinel, and the indexed writer handed that sentinel to the caller as the
 * answer (FP2-SOFTCACHE-LEG-VERDICTS-2026-11-30: {@code x must be positive
 * (given: -2147483648)}). These tests pin the replacement contract: published device
 * values flow per index, the unpublished work-group family answers the Vulkan floor,
 * and pnames outside the family keep the internal sentinel signal.
 */
class GlComputeLimitsTest {

    private static final int WORK_GROUP_COUNT = 0x91BE;
    private static final int WORK_GROUP_SIZE = 0x91BF;
    private static final int WORK_GROUP_INVOCATIONS = 0x90EB;
    private static final int SHARED_MEMORY_SIZE = 0x8262;
    private static final int UNIFORM_BLOCKS = 0x91BB;
    private static final int TEXTURE_IMAGE_UNITS = 0x91BC;
    private static final int IMAGE_UNIFORMS = 0x91BD;
    private static final int SHADER_STORAGE_BLOCKS = 0x90DB;

    @AfterEach
    void unpublish() {
        GlComputeLimits.unpublish();
    }

    private static void publishSynthetic() {
        GlComputeLimits.publish(
                new int[]{11, 22, 33},
                new int[]{256, 128, 64},
                512, 49152, 14, 96, 32, 24);
    }

    @Test
    void publishedValuesFlowPerIndex() {
        publishSynthetic();
        assertEquals(11, GlComputeLimits.answer(WORK_GROUP_COUNT, 0));
        assertEquals(22, GlComputeLimits.answer(WORK_GROUP_COUNT, 1));
        assertEquals(33, GlComputeLimits.answer(WORK_GROUP_COUNT, 2));
        assertEquals(256, GlComputeLimits.answer(WORK_GROUP_SIZE, 0));
        assertEquals(128, GlComputeLimits.answer(WORK_GROUP_SIZE, 1));
        assertEquals(64, GlComputeLimits.answer(WORK_GROUP_SIZE, 2),
                "the component fp2 validates third - the index must not be dropped");
        assertEquals(512, GlComputeLimits.answer(WORK_GROUP_INVOCATIONS, 0));
        assertEquals(49152, GlComputeLimits.answer(SHARED_MEMORY_SIZE, 0));
        assertEquals(14, GlComputeLimits.answer(UNIFORM_BLOCKS, 0));
        assertEquals(96, GlComputeLimits.answer(TEXTURE_IMAGE_UNITS, 0));
        assertEquals(32, GlComputeLimits.answer(IMAGE_UNIFORMS, 0));
        assertEquals(24, GlComputeLimits.answer(SHADER_STORAGE_BLOCKS, 0));
    }

    @Test
    void unpublishedWorkGroupFamilyAnswersTheVulkanFloor() {
        assertEquals(65535, GlComputeLimits.answer(WORK_GROUP_COUNT, 0));
        assertEquals(65535, GlComputeLimits.answer(WORK_GROUP_COUNT, 2));
        assertEquals(128, GlComputeLimits.answer(WORK_GROUP_SIZE, 0));
        assertEquals(128, GlComputeLimits.answer(WORK_GROUP_SIZE, 1));
        assertEquals(128, GlComputeLimits.answer(WORK_GROUP_INVOCATIONS, 0));
        assertEquals(16384, GlComputeLimits.answer(SHARED_MEMORY_SIZE, 0));
        // The per-stage descriptor answers have no floor story; unpublished they stay untracked.
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(UNIFORM_BLOCKS, 0));
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(TEXTURE_IMAGE_UNITS, 0));
    }

    @Test
    void pnamesOutsideTheFamilyKeepTheSentinel() {
        publishSynthetic();
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(0x0D33, 0),
                "GL_MAX_TEXTURE_SIZE is the scalar router's, not this family's");
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(0x8263, 0),
                "GL_MAX_COMPUTE_UNIFORM_COMPONENTS has no Vulkan-limit counterpart");
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(0x8264, 0),
                "GL_MAX_COMPUTE_ATOMIC_COUNTER_BUFFERS - no atomic-counter resource exists here");
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(0x8265, 0));
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(0x8266, 0));
    }

    @Test
    void outOfRangeIndexIsUntracked() {
        publishSynthetic();
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(WORK_GROUP_SIZE, 3));
        assertEquals(Integer.MIN_VALUE, GlComputeLimits.answer(WORK_GROUP_COUNT, -1));
    }

    @Test
    void uint32LimitsClampToTheIntRange() {
        GlComputeLimits.publish(
                new int[]{-1, 5, 6},
                new int[]{256, 128, 64},
                512, 49152, 14, 96, 32, 24);
        assertEquals(Integer.MAX_VALUE, GlComputeLimits.answer(WORK_GROUP_COUNT, 0),
                "a uint32 limit above 2^31-1 arrives as a negative int bit pattern and clamps");
        assertEquals(5, GlComputeLimits.answer(WORK_GROUP_COUNT, 1));
    }

    @Test
    void captureIndexedRouteAnswersWithoutAnEntry() {
        publishSynthetic();
        assertEquals(64, DirectGlCaptureEntry.getIntegerIndexed(WORK_GROUP_SIZE, 2));
        assertEquals(22, DirectGlCaptureEntry.getIntegerIndexed(WORK_GROUP_COUNT, 1));
        assertEquals(Integer.MIN_VALUE, DirectGlCaptureEntry.getIntegerIndexed(0x9999, 0),
                "an untracked pname keeps the internal signal - the writer settles it, not the router");
    }

    @Test
    void captureScalarRouteAnswersTheScalarFamily() throws Exception {
        publishSynthetic();
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previous = installed.get(null);
        installed.set(null, ctor.newInstance());
        try {
            assertEquals(512, DirectGlCaptureEntry.getInteger(WORK_GROUP_INVOCATIONS));
            assertEquals(49152, DirectGlCaptureEntry.getInteger(SHARED_MEMORY_SIZE));
            assertEquals(96, DirectGlCaptureEntry.getInteger(TEXTURE_IMAGE_UNITS));

            IntBuffer out = MemoryUtil.memAllocInt(1);
            try {
                assertTrue(DirectGlCaptureEntry.getIntegers(WORK_GROUP_INVOCATIONS, MemoryUtil.memAddress(out)),
                        "the checked scalar form reports the pname answered");
                assertEquals(512, out.get(0));
            } finally {
                MemoryUtil.memFree(out);
            }
        } finally {
            installed.set(null, previous);
        }
    }
}
