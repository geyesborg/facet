package org.soutalab.facet.vulkan.hud;

import org.soutalab.facet.vulkan.hal.TransientAttachmentSlab;

/**
 * The HUD cache's images: two colour faces (front and back) and one depth attachment, all bound into
 * the shared {@link TransientAttachmentSlab} (Neon ruling §2.2.1/§2.4: "OFF 時 0 MB、稼働中
 * {@code vkAllocateMemory} 0").
 * <p>
 * Why two colour faces: the ruling's §2.2.2 cache unit is a single layer, but item 0014's time-distributed
 * scheduling needs a place to <em>build</em> the next image while the last complete one is still being
 * presented. One face cannot do both - the redraw would be visible half-finished - so the front/back pair
 * Gnetum uses is kept, with the difference that the flip happens when the last pass of a measured
 * partition completes rather than on a fixed three-pass rotation.
 * <p>
 * Why one depth attachment: the HUD clears depth at the head of {@code renderGameOverlay} and tests only
 * the hotbar's 3D items against it, so depth never leaves the cache. The design therefore composes with a
 * plain premultiplied quad and needs no depth write-back shader (the reason the item-312 Tier A layer
 * measured 0/575 cacheable: it had no depth to test against). One shared depth image serves both faces
 * because only the face being built is ever attached.
 * <p>
 * The colour format is the swapchain's own ({@link #colorFormat()}), which is what makes the existing
 * over-class pipelines reusable unchanged: premultiplied content and an over-composite are the same
 * arithmetic as a Porter-Duff over onto the frame image. A mismatched format is refused rather than
 * silently sampled - a linear/sRGB mismatch here shows as a uniformly wrong brightness.
 * <p>
 * The class creates nothing until {@link #allocate} is asked for a size, and {@link #allocatedBytes()}
 * is 0 while it has not: that is the "0 MB while OFF" property, stated as a number a test can read. Image
 * creation goes through {@link Backing}, a recording fake in tests and the Vulkan implementation in
 * production, so the allocation arithmetic (one slab claim per image, alignment honoured, every claim
 * released) is testable without a GPU.
 */
public final class HudCacheTarget implements AutoCloseable {

    /** The number of colour faces: front is presented, back is built. */
    public static final int FACE_COUNT = 2;

    /** Front face: the image being presented. */
    public static final int FRONT = 0;
    /** Back face: the image a distributed redraw accumulates into. */
    public static final int BACK = 1;

    /**
     * The device-side seam. Production is {@link VulkanImages}; tests record calls and hand back synthetic
     * handles, so nothing here needs a device to be verified.
     */
    public interface Backing {
        long createImage(int format, int width, int height, boolean depth);

        long createView(long image, int format, boolean depth);

        void destroyView(long view);

        void destroyImage(long image);

        /** {@return the image's required allocation size in bytes}. */
        long memorySize(long image);

        /** {@return the image's required alignment in bytes}. */
        int memoryAlignment(long image);

        void bindImage(long image, long memory, long offset);
    }

    private final Backing backing;
    private final TransientAttachmentSlab slab;

    private int colorFormat;
    private int depthFormat;
    private int width;
    private int height;

    private final long[] faceImages = new long[FACE_COUNT];
    private final long[] faceViews = new long[FACE_COUNT];
    private final TransientAttachmentSlab.Allocation[] faceAllocations =
            new TransientAttachmentSlab.Allocation[FACE_COUNT];
    private long depthImage;
    private long depthView;
    private TransientAttachmentSlab.Allocation depthAllocation;
    private long allocatedBytes;
    private long allocationsMade;
    private long releasesMade;

    public HudCacheTarget(Backing backing, TransientAttachmentSlab slab, int colorFormat, int depthFormat) {
        this.backing = backing;
        this.slab = slab;
        this.colorFormat = colorFormat;
        this.depthFormat = depthFormat;
    }

    /**
     * Allocates (or re-allocates) the faces for one size and format pair. A call with the size and formats
     * already held is a no-op, so a per-frame call site does not churn images; a call with a different size
     * releases everything first, because a face cannot be resized in place.
     *
     * @return whether the images are allocated for the requested shape
     */
    public boolean allocate(int width, int height, int colorFormat, int depthFormat) {
        if (width <= 0 || height <= 0 || colorFormat == 0 || depthFormat == 0) {
            return false;
        }
        if (this.width == width && this.height == height && this.colorFormat == colorFormat
                && this.depthFormat == depthFormat && this.depthImage != 0L) {
            return true;
        }
        releaseImages();
        this.width = width;
        this.height = height;
        this.colorFormat = colorFormat;
        this.depthFormat = depthFormat;
        try {
            for (int face = 0; face < FACE_COUNT; face++) {
                this.faceImages[face] = this.backing.createImage(colorFormat, width, height, false);
                claim(face, this.faceImages[face]);
                this.faceViews[face] = this.backing.createView(this.faceImages[face], colorFormat, false);
            }
            this.depthImage = this.backing.createImage(depthFormat, width, height, true);
            claimDepth(this.depthImage);
            this.depthView = this.backing.createView(this.depthImage, depthFormat, true);
        } catch (RuntimeException failure) {
            releaseImages();
            throw failure;
        }
        return true;
    }

    private void claim(int face, long image) {
        long size = this.backing.memorySize(image);
        int alignment = this.backing.memoryAlignment(image);
        TransientAttachmentSlab.Allocation allocation = this.slab.acquire(size, alignment);
        this.faceAllocations[face] = allocation;
        this.backing.bindImage(image, allocation.memory(), allocation.offset());
        this.allocatedBytes += size;
        this.allocationsMade++;
    }

    private void claimDepth(long image) {
        long size = this.backing.memorySize(image);
        int alignment = this.backing.memoryAlignment(image);
        this.depthAllocation = this.slab.acquire(size, alignment);
        this.backing.bindImage(image, this.depthAllocation.memory(), this.depthAllocation.offset());
        this.allocatedBytes += size;
        this.allocationsMade++;
    }

    /** {@return the colour image of one face, or 0 when nothing is allocated}. */
    public long faceImage(int face) {
        return face >= 0 && face < FACE_COUNT ? this.faceImages[face] : 0L;
    }

    /** {@return the colour view of one face, or 0 when nothing is allocated}. */
    public long faceView(int face) {
        return face >= 0 && face < FACE_COUNT ? this.faceViews[face] : 0L;
    }

    /** {@return the shared depth view, or 0 when nothing is allocated}. */
    public long depthView() {
        return this.depthView;
    }

    /** {@return the shared depth image, or 0 when nothing is allocated}. */
    public long depthImage() {
        return this.depthImage;
    }

    public int width() {
        return this.width;
    }

    public int height() {
        return this.height;
    }

    public int colorFormat() {
        return this.colorFormat;
    }

    public int depthFormat() {
        return this.depthFormat;
    }

    /** {@return the bytes the slab holds for the cache, 0 while nothing is allocated}. */
    public long allocatedBytes() {
        return this.allocatedBytes;
    }

    /** {@return how many slab claims were made (one per image, never one per frame)}. */
    public long allocationsMade() {
        return this.allocationsMade;
    }

    /** {@return how many slab claims were released}. */
    public long releasesMade() {
        return this.releasesMade;
    }

    /** {@return whether the faces stand for one shape and both formats}. */
    public boolean allocated() {
        return this.depthImage != 0L && this.faceImages[FRONT] != 0L && this.faceImages[BACK] != 0L;
    }

    /** Releases every image and its slab claim; the object stays usable for a later allocate. */
    public void releaseImages() {
        for (int face = 0; face < FACE_COUNT; face++) {
            if (this.faceViews[face] != 0L) {
                this.backing.destroyView(this.faceViews[face]);
                this.faceViews[face] = 0L;
            }
            if (this.faceImages[face] != 0L) {
                this.backing.destroyImage(this.faceImages[face]);
                this.faceImages[face] = 0L;
            }
            if (this.faceAllocations[face] != null) {
                this.slab.release(this.faceAllocations[face]);
                this.faceAllocations[face] = null;
                this.releasesMade++;
            }
        }
        if (this.depthView != 0L) {
            this.backing.destroyView(this.depthView);
            this.depthView = 0L;
        }
        if (this.depthImage != 0L) {
            this.backing.destroyImage(this.depthImage);
            this.depthImage = 0L;
        }
        if (this.depthAllocation != null) {
            this.slab.release(this.depthAllocation);
            this.depthAllocation = null;
            this.releasesMade++;
        }
        this.allocatedBytes = 0L;
    }

    @Override
    public void close() {
        releaseImages();
    }

    /**
     * The cache's image usage flags: the colour faces are attachments, sampled by the composite, and
     * cleared by the first pass of a cycle; the depth image is an attachment only and is never sampled
     * (the design's "depth is closed inside the cache").
     */
    public static int colorUsage() {
        return org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT
                | org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_SAMPLED_BIT
                | org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    }

    /** The depth attachment's usage: cleared and tested, never sampled. */
    public static int depthUsage() {
        return org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT
                | org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    }

    /**
     * The design's memory estimate for one cache: colour faces at 4 bytes per pixel {,} depth at 4 bytes,
     * summed over {@link #FACE_COUNT}. Reported so a leg can compare the real allocation with the design's
     * {@code [理論値からの演繹]} figure (1280x720 ≈ 7.4 MB, 1920x1080 ≈ 16.6 MB) instead of asserting it.
     */
    public static long estimatedBytes(int width, int height) {
        if (width <= 0 || height <= 0) {
            return 0L;
        }
        return (long) width * height * 4L * (FACE_COUNT + 1);
    }
}
