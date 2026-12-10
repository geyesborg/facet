package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for R-287 Neon B §4: {@code TextureCopyService.facet$getTexImage} must apply the same
 * borrowed-present-image row-order conversion ({@code PresentFlip.flipY} + {@code PresentFlip.reverseRows})
 * as {@code facet$readPixels}, so screenshots taken via {@code glGetTexImage} on a borrowed swapchain
 * image are returned in GL bottom-first row order rather than upside-down.
 * <p>
 * Execution tests exercise the conversion the contract exists for: {@link PresentFlip} is pure and
 * stateless, so every function is verified numerically - the rectangle and viewport origins, the
 * front-face inversion, the fragment-coordinate scale and bias, the blit axis and the row reversal -
 * and {@code TextureCopyService.facet$borrowedFrameImage}'s decision table runs against a proxy
 * {@link TextureCopyService.Host}: a live borrow's image converts, a released borrow's presented
 * image still converts, and an owned or foreign image does not. The readback seat inside
 * {@code facet$getTexImage} is device-bound and remains a documented structural exception per
 * {@code docs/test-contracts.md}.
 */
final class TextureCopyServiceGetTexImageFlipContractTest {

    private static final int VK_FRONT_FACE_CLOCKWISE = org.lwjgl.vulkan.VK10.VK_FRONT_FACE_CLOCKWISE;
    private static final int VK_FRONT_FACE_COUNTER_CLOCKWISE = org.lwjgl.vulkan.VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static TextureCopyService.Host host(Map<String, Object> answers) {
        return (TextureCopyService.Host) Proxy.newProxyInstance(
                TextureCopyServiceGetTexImageFlipContractTest.class.getClassLoader(),
                new Class<?>[] {TextureCopyService.Host.class},
                (proxy, method, args) -> {
                    Object answer = answers.get(method.getName());
                    if (answer != null) {
                        return answer;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == long.class) return 0L;
                    if (type == int.class) return 0;
                    if (type == boolean.class) return false;
                    return null;
                });
    }

    private static Map<String, Object> answers(Object... pairs) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static boolean borrowedFrameImage(TextureCopyService service, long image) throws ReflectiveOperationException {
        Method method = TextureCopyService.class.getDeclaredMethod("facet$borrowedFrameImage", long.class);
        method.setAccessible(true);
        return (boolean) method.invoke(service, image);
    }

    private static org.soutalab.facet.vulkan.hal.PresentEngine.BorrowedImage borrow(
            long image, boolean valid) throws ReflectiveOperationException {
        org.soutalab.facet.vulkan.hal.PresentEngine owner =
                TestInstances.allocate(org.soutalab.facet.vulkan.hal.PresentEngine.class);
        setField(owner, "generation", 7L);
        org.soutalab.facet.vulkan.hal.PresentEngine.BorrowedImage borrow =
                TestInstances.allocate(org.soutalab.facet.vulkan.hal.PresentEngine.BorrowedImage.class);
        setField(borrow, "owner", owner);
        setField(borrow, "image", image);
        setField(borrow, "generation", 7L);
        setField(borrow, "valid", valid);
        return borrow;
    }

    // ---- Execution tests: the conversion arithmetic itself -------------------

    @Test
    void flipYConvertsGlOrderRectanglesToDisplayRows() {
        assertEquals(720 - (276 + 84), PresentFlip.flipY(720, 276, 84),
                "the measured BH-09 rectangle lands on display rows 360..443");
        assertEquals(360, PresentFlip.flipY(720, 276, 84));
        assertEquals(0, PresentFlip.flipY(720, 0, 720),
                "the full frame flips onto itself");
        assertEquals(720, PresentFlip.flipY(720, 0, 0),
                "a zero-height rectangle at the bottom edge maps to the frame's far edge");
    }

    @Test
    void flipViewportYIsTheFarEdgeNotTheFlippedNearEdge() {
        assertEquals(720, PresentFlip.flipViewportY(720, 0),
                "the full-frame viewport origin is the frame height, not zero -"
                        + " passing flipY here clips every flipped draw one frame above the image");
        assertEquals(640f, PresentFlip.flipViewportY(720f, 80f), 0.0f,
                "the float form is the same far-edge conversion");
        // The two conversions genuinely differ: a scissor and a viewport of one rectangle must not share them.
        assertTrue(PresentFlip.flipViewportY(720, 276) != PresentFlip.flipY(720, 276, 84),
                "the viewport conversion and the rectangle conversion are not interchangeable");
    }

    @Test
    void frontFaceInvertsExactlyWhenFlipped() {
        assertEquals(VK_FRONT_FACE_CLOCKWISE,
                PresentFlip.frontFace(VK_FRONT_FACE_CLOCKWISE, false),
                "an unflipped draw keeps its pipeline's baked front face");
        assertEquals(VK_FRONT_FACE_COUNTER_CLOCKWISE,
                PresentFlip.frontFace(VK_FRONT_FACE_CLOCKWISE, true),
                "a flipped clockwise pipeline runs counter-clockwise");
        assertEquals(VK_FRONT_FACE_CLOCKWISE,
                PresentFlip.frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE, true),
                "the inversion is symmetric");
    }

    @Test
    void fragCoordScaleAndBiasRecoverTheGlOrderCoordinate() {
        // gl_FragCoord.y * scale + bias must be the GL-order coordinate: unchanged unflipped,
        // mirrored around the frame flipped.
        assertEquals(1.0f, PresentFlip.fragCoordScale(false), 0.0f);
        assertEquals(0.0f, PresentFlip.fragCoordBias(false, 720), 0.0f);
        assertEquals(-1.0f, PresentFlip.fragCoordScale(true), 0.0f);
        assertEquals(720.0f, PresentFlip.fragCoordBias(true, 720), 0.0f);
        float displayY = 100.0f;
        float glY = displayY * PresentFlip.fragCoordScale(true) + PresentFlip.fragCoordBias(true, 720);
        assertEquals(620.0f, glY, 0.0f,
                "display row 100 of 720 is GL row 620");
    }

    @Test
    void flipBlitAxisSwapsTheEndpointsIntoAscendingDisplayOrder() {
        assertArrayEquals(new int[] {720 - 400, 720 - 100}, PresentFlip.flipBlitAxis(720, 100, 400),
                "GL rows 100..400 are display rows 320..620, ascending");
    }

    @Test
    void reverseRowsReordersPixelsBottomFirst() {
        // A 3x2 image read back top-first (display order): rows [1 2 3] then [4 5 6].
        int[] pixels = {1, 2, 3, 4, 5, 6};
        PresentFlip.reverseRows(pixels, 3, 2);
        assertArrayEquals(new int[] {4, 5, 6, 1, 2, 3}, pixels,
                "the GL readback contract is bottom-first, so the rows swap");
        // Odd heights leave the middle row in place; within-row order is untouched.
        int[] odd = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};
        PresentFlip.reverseRows(odd, 4, 3);
        assertArrayEquals(new int[] {9, 10, 11, 12, 5, 6, 7, 8, 1, 2, 3, 4}, odd,
                "row order reverses, column order does not");
    }

    // ---- Execution tests: the borrowed-frame decision table -------------------

    @Test
    void borrowedFrameImageConvertsExactlyTheBorrowedRows() throws ReflectiveOperationException {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        setField(target, "colorImage", 0xA11CEL);
        TextureCopyService service = new TextureCopyService(host(answers("frameTarget", target)));

        assertFalse(borrowedFrameImage(service, 0xA11CEL),
                "the owned image is in GL order already - no conversion");

        // A live borrow: the accessor answers the borrowed image, whose rows are display order.
        org.soutalab.facet.vulkan.hal.PresentEngine.BorrowedImage live = borrow(0xB0770L, true);
        setField(target, "presentBorrow", live);
        assertTrue(borrowedFrameImage(service, 0xB0770L),
                "a live borrow's image converts");
        assertFalse(borrowedFrameImage(service, 0xA11CEL),
                "the owned image behind the live borrow still does not convert");
        assertFalse(borrowedFrameImage(service, 0xF0E1L),
                "an image the frame target does not name never converts");

        // The borrow released after a direct present: the last presented frame's borrowed image
        // keeps its display row order, so a between-frames read of it still converts.
        setField(live, "valid", false);
        setField(target, "lastPresentedColorImage", 0xB0770L);
        setField(target, "lastPresentedWasBorrowed", true);
        assertTrue(borrowedFrameImage(service, 0xB0770L),
                "the released borrow's presented image still converts - the between-frames screenshot");
        // A presented frame that was NOT borrowed was flipped at the present blit: no conversion.
        setField(target, "lastPresentedWasBorrowed", false);
        assertFalse(borrowedFrameImage(service, 0xB0770L),
                "an unborrowed presented frame is in GL order already");
    }

    @Test
    void borrowedFrameImageIsFalseWithoutAGllessTarget() throws ReflectiveOperationException {
        TextureCopyService noTarget = new TextureCopyService(host(answers()));
        assertFalse(borrowedFrameImage(noTarget, 0xB0770L),
                "no frame target means nothing is a borrowed frame image");
    }

    // ---- Documented structural exception (docs/test-contracts.md) -------------

    /**
     * Structural exception: the readback inside {@code facet$getTexImage} runs
     * {@code readImageRectangle} on a live device, so the seat applying the conversion cannot
     * execute here. The decision that selects it is executed above; this pin certifies the serve
     * wires the flip into its readback call and its pixel packing.
     */
    @Test
    void getTexImageAppliesTheFlipInItsReadback() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
        int start = source.indexOf("public boolean facet$getTexImage(");
        int end = source.indexOf("private int getTexImageServes;", start);
        assertTrue(start > 0 && end > start, "facet$getTexImage body must be locatable");
        String body = source.substring(start, end);
        assertTrue(body.contains("facet$borrowedFrameImage(image)"),
                "facet$getTexImage must check facet$borrowedFrameImage(image)");
        assertTrue(body.contains("PresentFlip.flipY("),
                "facet$getTexImage must flip Y when reading a borrowed frame image");
        assertTrue(body.contains("PresentFlip.reverseRows("),
                "facet$getTexImage must reverse rows when reading a borrowed frame image");
    }
}
