package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hud.HudCacheTarget;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The HUD cache target's allocation arithmetic (q-facet-v041-0010): the cache owns no memory of its
 * own - every image is one claim on the shared slab - and it is 0 bytes while nothing is allocated,
 * which is the ruling's "0 MB when OFF, zero vkAllocateMemory while running" stated as numbers.
 */
class HudCacheTargetTest {

    private static final class RecordingSlabBacking implements TransientAttachmentSlab.Backing {
        final List<Long> allocations = new ArrayList<>();
        final List<Long> frees = new ArrayList<>();
        private long next = 0x1000L;

        @Override
        public long allocate(long bytes) {
            this.allocations.add(bytes);
            long handle = this.next;
            this.next += 0x1000L;
            return handle;
        }

        @Override
        public void free(long handle) {
            this.frees.add(handle);
        }
    }

    /** A recording image backing: colour images cost w*h*4, depth w*h*4, alignment 256. */
    private static final class RecordingImages implements HudCacheTarget.Backing {
        final List<String> calls = new ArrayList<>();
        /** Set to hold releases back, as the retire queue does until the GPU is done. */
        List<Runnable> retired;
        private long next = 1L;
        private int lastWidth;
        private int lastHeight;

        @Override
        public long createImage(int format, int width, int height, boolean depth) {
            this.lastWidth = width;
            this.lastHeight = height;
            this.calls.add("createImage:" + (depth ? "depth" : "colour"));
            return this.next++;
        }

        @Override
        public long createView(long image, int format, boolean depth) {
            this.calls.add("createView");
            return 1000L + image;
        }

        @Override
        public void destroyView(long view) {
            this.calls.add("destroyView");
        }

        @Override
        public void destroyImage(long image) {
            this.calls.add("destroyImage");
        }

        @Override
        public long memorySize(long image) {
            return (long) this.lastWidth * this.lastHeight * 4L;
        }

        @Override
        public int memoryAlignment(long image) {
            return 256;
        }

        @Override
        public void bindImage(long image, long memory, long offset) {
            this.calls.add("bind:" + offset);
        }

        @Override
        public void retire(Runnable release) {
            if (this.retired == null) {
                release.run();
            } else {
                this.retired.add(release);
            }
        }
    }

    private static HudCacheTarget target(RecordingImages images, TransientAttachmentSlab slab) {
        return new HudCacheTarget(images, slab, 44, 130);
    }

    @Test
    void nothingIsAllocatedUntilAllocateIsCalled() {
        RecordingSlabBacking slabBacking = new RecordingSlabBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(slabBacking)) {
            HudCacheTarget target = target(new RecordingImages(), slab);
            assertEquals(0L, target.allocatedBytes());
            assertFalse(target.allocated());
            assertEquals(0L, target.faceImage(HudCacheTarget.FRONT));
            assertEquals(0L, target.depthView());
        }
    }

    @Test
    void allocateClaimsExactlyOneSlabRangePerImage() {
        RecordingSlabBacking slabBacking = new RecordingSlabBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(slabBacking)) {
            RecordingImages images = new RecordingImages();
            HudCacheTarget target = target(images, slab);
            assertTrue(target.allocate(320, 180, 44, 130));
            assertTrue(target.allocated());
            // Two colour faces + one depth = three claims, and the byte total is their sum.
            assertEquals(3L, target.allocationsMade());
            assertEquals(3L * 320L * 180L * 4L, target.allocatedBytes());
            assertEquals(HudCacheTarget.estimatedBytes(320, 180), target.allocatedBytes());
            assertNotEquals(0L, target.faceImage(HudCacheTarget.FRONT));
            assertNotEquals(0L, target.faceImage(HudCacheTarget.BACK));
            assertNotEquals(target.faceImage(HudCacheTarget.FRONT), target.faceImage(HudCacheTarget.BACK));
            // The slab grew with its own backing allocations; the cache never allocates memory itself.
            assertFalse(slabBacking.allocations.isEmpty());
        }
    }

    @Test
    void allocateWithTheSameShapeIsANoOp() {
        RecordingSlabBacking slabBacking = new RecordingSlabBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(slabBacking)) {
            HudCacheTarget target = target(new RecordingImages(), slab);
            assertTrue(target.allocate(320, 180, 44, 130));
            long claims = target.allocationsMade();
            assertTrue(target.allocate(320, 180, 44, 130));
            assertEquals(claims, target.allocationsMade());
            assertEquals(0L, target.releasesMade());
        }
    }

    @Test
    void resizeReleasesEveryClaimBeforeReallocating() {
        RecordingSlabBacking slabBacking = new RecordingSlabBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(slabBacking)) {
            HudCacheTarget target = target(new RecordingImages(), slab);
            assertTrue(target.allocate(320, 180, 44, 130));
            assertTrue(target.allocate(640, 360, 44, 130));
            assertEquals(3L, target.releasesMade());
            assertEquals(6L, target.allocationsMade());
            assertEquals(HudCacheTarget.estimatedBytes(640, 360), target.allocatedBytes());
            target.releaseImages();
            assertEquals(6L, target.releasesMade());
            assertEquals(0L, target.allocatedBytes());
            assertFalse(target.allocated());
        }
    }

    @Test
    void imagesAndMemoryStayAliveUntilTheGpuIsDone() {
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(new RecordingSlabBacking())) {
            RecordingImages images = new RecordingImages();
            images.retired = new ArrayList<>();
            HudCacheTarget target = target(images, slab);
            assertTrue(target.allocate(320, 180, 44, 130));
            // A resize, then a release: the old and the new set are both still in use by the GPU.
            assertTrue(target.allocate(640, 360, 44, 130));
            target.releaseImages();
            assertFalse(target.allocated());
            assertFalse(images.calls.contains("destroyView"));
            assertFalse(images.calls.contains("destroyImage"));
            assertEquals(6, slab.liveAllocations());
            images.retired.forEach(Runnable::run);
            assertEquals(6L, images.calls.stream().filter("destroyView"::equals).count());
            assertEquals(6L, images.calls.stream().filter("destroyImage"::equals).count());
            assertEquals(0, slab.liveAllocations());
        }
    }

    @Test
    void invalidShapesAreRefusedWithoutAllocating() {
        RecordingSlabBacking slabBacking = new RecordingSlabBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(slabBacking)) {
            HudCacheTarget target = target(new RecordingImages(), slab);
            assertFalse(target.allocate(0, 180, 44, 130));
            assertFalse(target.allocate(320, -1, 44, 130));
            assertFalse(target.allocate(320, 180, 0, 130));
            assertEquals(0L, target.allocationsMade());
        }
    }

    @Test
    void usageFlagsKeepDepthUnsampledAndColourCompositeReady() {
        assertNotEquals(0, HudCacheTarget.colorUsage()
                & org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT);
        assertNotEquals(0, HudCacheTarget.colorUsage()
                & org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_SAMPLED_BIT);
        assertEquals(0, HudCacheTarget.depthUsage()
                & org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_SAMPLED_BIT);
        assertNotEquals(0, HudCacheTarget.depthUsage()
                & org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT);
    }

    @Test
    void layoutsStartUndefinedAndResetOnResizeOrRelease() {
        RecordingSlabBacking slabBacking = new RecordingSlabBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(slabBacking)) {
            HudCacheTarget target = target(new RecordingImages(), slab);
            assertTrue(target.allocate(320, 180, 44, 130));
            assertEquals(0, target.faceLayout(HudCacheTarget.FRONT));
            assertEquals(0, target.faceLayout(HudCacheTarget.BACK));
            assertEquals(0, target.depthLayout());

            target.noteFaceLayout(HudCacheTarget.FRONT, 5);
            target.noteFaceLayout(HudCacheTarget.BACK, 1);
            target.noteDepthLayout(3);
            assertEquals(5, target.faceLayout(HudCacheTarget.FRONT));
            assertEquals(1, target.faceLayout(HudCacheTarget.BACK));
            assertEquals(3, target.depthLayout());

            assertTrue(target.allocate(640, 360, 44, 130));
            assertEquals(0, target.faceLayout(HudCacheTarget.FRONT));
            assertEquals(0, target.faceLayout(HudCacheTarget.BACK));
            assertEquals(0, target.depthLayout());
        }
    }
}
