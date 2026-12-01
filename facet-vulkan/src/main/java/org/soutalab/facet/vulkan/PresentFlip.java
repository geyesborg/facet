/*
 * Facet (LGPL-3.0). See the repository root for the licence texts.
 */
package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_CLOCKWISE;
import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;

/**
 * The borrowed-present Y flip (Neon ruling P21, improved d1): the one place the
 * flip arithmetic lives, shared by every seat that draws into, clears, blits or
 * reads back a borrowed swapchain image.
 *
 * <p>The row-order contract the arithmetic serves: every image this renderer
 * owns is kept in GL order (memory row 0 is the picture's bottom), and the
 * composed present flips once in {@code VulkanSwapchain.recordPresentBlit}. A
 * borrowed swapchain image skips that blit, so it must be rendered directly in
 * display order (row 0 is the picture's top). Drawing into it with a
 * negative-height {@code VkViewport} performs the flip in the rasterizer at no
 * per-frame cost; the values below are the conversions every borrowed seat
 * applies to its GL-order rectangles, its baked front face and the fragment
 * stage's window coordinates.
 *
 * <p>All functions are pure and stateless: a seat decides <em>whether</em> the
 * target in front of it is borrowed, and asks here <em>what</em> the flipped
 * values are.
 */
public final class PresentFlip {

    private PresentFlip() {
    }

    /**
     * The Vulkan Y of a GL-order rectangle's far edge conversion: a rectangle
     * whose GL-order rows are {@code y .. y + height} inside a frame of
     * {@code frameHeight} rows starts at display row
     * {@code frameHeight - (y + height)}. Used for scissor origins and
     * readback row offsets. A negative-height viewport origin is a different
     * conversion - see {@link #flipViewportY(int, int)}.
     */
    public static int flipY(int frameHeight, int y, int height) {
        return frameHeight - (y + height);
    }

    /**
     * The origin {@code y} a negative-height {@code VkViewport} must carry so
     * the rasterizer lands a GL-order rectangle on the display rows
     * {@code flipY(frameHeight, y, height) .. + height}: under the Vulkan
     * viewport transform a height of {@code -H} maps NDC {@code y_d} onto the
     * framebuffer rows {@code [viewport.y - H, viewport.y]}, so the origin is
     * the rectangle's <em>far</em> edge in display order,
     * {@code frameHeight - y} - for the full frame ({@code y = 0}) that is
     * {@code frameHeight} itself, not {@code 0}. Passing {@link #flipY} here
     * instead clips every flipped draw one full frame above the image.
     */
    public static int flipViewportY(int frameHeight, int y) {
        return frameHeight - y;
    }

    /** The float form of {@link #flipViewportY(int, int)}, for seats whose rectangles are float-scaled. */
    public static float flipViewportY(float frameHeight, float y) {
        return frameHeight - y;
    }

    /** The front face a draw must run under: the pipeline's baked base, inverted exactly when flipped. */
    public static int frontFace(int baseFrontFace, boolean flip) {
        if (!flip) {
            return baseFrontFace;
        }
        return baseFrontFace == VK_FRONT_FACE_CLOCKWISE
                ? VK_FRONT_FACE_COUNTER_CLOCKWISE : VK_FRONT_FACE_CLOCKWISE;
    }

    /** The {@code facet_fragCoordY} scale: {@code gl_FragCoord.y} and the {@code dFdy} family scale by it. */
    public static float fragCoordScale(boolean flip) {
        return flip ? -1.0f : 1.0f;
    }

    /** The {@code facet_fragCoordY} bias: {@code gl_FragCoord.y * scale + bias} is the GL-order coordinate. */
    public static float fragCoordBias(boolean flip, int frameHeight) {
        return flip ? (float) frameHeight : 0.0f;
    }

    /**
     * The blit axis conversion for the borrowed side of a framebuffer blit:
     * GL-order endpoints {@code y0, y1} become display-order endpoints
     * {@code frameHeight - y1, frameHeight - y0}, in ascending order.
     *
     * @return {@code {flippedY0, flippedY1}}
     */
    public static int[] flipBlitAxis(int frameHeight, int y0, int y1) {
        return new int[] {frameHeight - y1, frameHeight - y0};
    }

    /**
     * Reverses the rows of a {@code width} x {@code height} ARGB pixel array in
     * place: a borrowed image's rows come out of a readback top-first, and the
     * GL readback contract is bottom-first.
     */
    public static void reverseRows(int[] pixels, int width, int height) {
        for (int row = 0; row < height / 2; row++) {
            int top = row * width;
            int bottom = (height - 1 - row) * width;
            for (int x = 0; x < width; x++) {
                int swap = pixels[top + x];
                pixels[top + x] = pixels[bottom + x];
                pixels[bottom + x] = swap;
            }
        }
    }
}
