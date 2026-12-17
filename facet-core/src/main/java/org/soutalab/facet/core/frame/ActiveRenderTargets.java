package org.soutalab.facet.core.frame;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * The concrete attachments a {@code dynamic_rendering} pass renders into right now: opaque image-view
 * handles owned by the Vulkan HAL ({@code TransientAttachmentSlab} or {@code PresentSwapchain}), the
 * formats those views were created with (Vulkan {@code VkFormat} values, carried opaquely - the core
 * contract never interprets them), and the render area. This is the facet-native replacement for
 * every framebuffer-name indirection the old GLSM-shaped interfaces carried: the decision about which
 * images exist belongs to the HAL's target pool alone (design section 2.3, gap G-2).
 */
public record ActiveRenderTargets(
        List<RenderTargetView> colorAttachments,
        RenderTargetView depthAttachment,
        int width,
        int height) {

    public ActiveRenderTargets {
        colorAttachments = List.copyOf(Objects.requireNonNull(colorAttachments, "colorAttachments"));
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("render area must be positive: " + width + "x" + height);
        }
    }

    /**
     * Builds the immutable colour list for a new {@code ActiveRenderTargets} from a
     * locally built array, without the double copy the usual builder shape pays
     * (#1822): an {@code ArrayList} plus its backing array, then this record's
     * defensive {@code List.copyOf} allocating a second array. The returned list
     * is the one the record constructor keeps as-is - {@code List.copyOf} returns
     * an already-immutable list unchanged - so the array passed here becomes the
     * list's only backing store.
     *
     * <p>The array is trusted: the caller must fill exactly the first
     * {@code count} slots with non-null views (the same null rejection
     * {@code List.copyOf} applies) and must not retain or mutate the array
     * afterwards. When {@code count} is below the array length the array is
     * trimmed with a single copy; that is still one array fewer than the
     * list-plus-copy shape.
     */
    public static List<RenderTargetView> immutableColorList(RenderTargetView[] views, int count) {
        Objects.requireNonNull(views, "views");
        if (count < 0 || count > views.length) {
            throw new IllegalArgumentException("count " + count + " outside array of " + views.length);
        }
        return count == views.length
                ? List.of(views)
                : List.of(Arrays.copyOf(views, count));
    }

    /** One attachment of an {@link ActiveRenderTargets}: a view handle, its format, and its load/store ops. */
    public record RenderTargetView(long imageViewHandle, int format, LoadOp loadOp, StoreOp storeOp) {
        public RenderTargetView {
            Objects.requireNonNull(loadOp, "loadOp");
            Objects.requireNonNull(storeOp, "storeOp");
        }
    }

    /** What happens to an attachment's previous contents when a pass begins (VkAttachmentLoadOp). */
    public enum LoadOp {
        LOAD, CLEAR, DONT_CARE
    }

    /** What happens to an attachment's contents when a pass ends (VkAttachmentStoreOp). */
    public enum StoreOp {
        STORE, DONT_CARE, NONE
    }
}
