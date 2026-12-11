package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the F2 screenshot seat: every refusal gate in
 * {@code TextureCopyService.facet$getTexImage} must name itself through
 * {@code noteGetTexImageRefusal} before returning {@code false}. A gate that answers in silence
 * leaves the caller's buffer zeroed - a black PNG with no log line - which is the failure shape a
 * player reported on 2026-12-07 and the reason the sibling {@code facet$readPixels} refusals are
 * already logged. The capture entry must likewise surface an unserved read (including the
 * no-backend case the service never sees) on its {@code FACET_GET_TEX_IMAGE_UNSERVED} line.
 * <p>
 * Execution tests run the real {@link TextureCopyService#facet$getTexImage} against a proxy
 * {@link TextureCopyService.Host} and capture the refusal lines it prints: the request-shape,
 * no-identity, no-image, wait-for-idle, capacity and extent gates are all reached before any
 * device work, and the window fallback is observable through the
 * {@code FACET_GET_TEX_IMAGE_WINDOW} line and its counter. The copy-read gate and the served
 * readback are device-bound and remain a documented structural exception per
 * {@code docs/test-contracts.md}.
 */
final class TextureCopyServiceGetTexImageRefusalContractTest {

    private static final int GL_RGBA = 0x1908;
    private static final int GL_BGRA = 0x80E1;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_INT_8_8_8_8 = 0x8035;
    private static final int GL_UNSIGNED_INT_8_8_8_8_REV = 0x8367;

    private final ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
    private PrintStream savedOut;

    @BeforeEach
    void captureStdout() {
        this.savedOut = System.out;
        System.setOut(new PrintStream(this.capturedOut));
    }

    @AfterEach
    void restoreStdout() {
        System.setOut(this.savedOut);
    }

    private String output() {
        System.out.flush();
        return this.capturedOut.toString();
    }

    private static long longField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(target);
    }

    private static int intField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(target);
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** A host whose answers come from {@code answers}, defaulting to zeros/nulls. */
    private static TextureCopyService.Host host(Map<String, Object> answers) {
        return (TextureCopyService.Host) Proxy.newProxyInstance(
                TextureCopyServiceGetTexImageRefusalContractTest.class.getClassLoader(),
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

    private static GllessFrameTarget frameTargetWithImage(long image) throws ReflectiveOperationException {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        setField(target, "colorImage", image);
        return target;
    }

    private static String refusalGate(String output) {
        int at = output.indexOf("FACET_GET_TEX_IMAGE_REFUSED");
        if (at < 0) {
            return null;
        }
        int gate = output.indexOf("gate=", at);
        return gate < 0 ? null : output.substring(gate + 5, output.indexOf('\n', gate)).trim();
    }

    // ---- Execution tests ------------------------------------------------------

    @Test
    void requestShapeGateNamesItselfForEveryBadDimension() {
        TextureCopyService service = new TextureCopyService(host(answers()));
        int[][] badShapes = {
                // textureName, level, format, type: one bad dimension each
                {7, 1, GL_RGBA, GL_UNSIGNED_BYTE},          // mip level
                {0, 0, GL_RGBA, GL_UNSIGNED_BYTE},          // no texture name
                {-3, 0, GL_RGBA, GL_UNSIGNED_BYTE},         // negative name
                {7, 0, 0x1903, GL_UNSIGNED_BYTE},           // GL_RED is not packable
                {7, 0, GL_RGBA, 0x1406},                    // GL_FLOAT is not packable
        };
        for (int[] shape : badShapes) {
            this.capturedOut.reset();
            assertFalse(service.facet$getTexImage(shape[0], shape[1], shape[2], shape[3], 0x1000L),
                    "a bad request shape must be refused");
            assertEquals("request-shape", refusalGate(output()),
                    "the refusal names its gate for shape " + java.util.Arrays.toString(shape));
        }
        // A zero address is a bad shape too.
        this.capturedOut.reset();
        assertFalse(service.facet$getTexImage(7, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L));
        assertEquals("request-shape", refusalGate(output()));
    }

    @Test
    void validShapePassesTheFirstGateAndReachesNoIdentity() throws ReflectiveOperationException {
        TextureCopyService service = new TextureCopyService(host(answers(
                "identityForColorTexture", Long.MIN_VALUE,
                "mainTargetIdentity", Long.MIN_VALUE)));
        for (int format : new int[] {GL_RGBA, GL_BGRA}) {
            for (int type : new int[] {GL_UNSIGNED_BYTE, GL_UNSIGNED_INT_8_8_8_8, GL_UNSIGNED_INT_8_8_8_8_REV}) {
                this.capturedOut.reset();
                assertFalse(service.facet$getTexImage(7, 0, format, type, 0x1000L),
                        "an unplaceable name is refused");
                assertEquals("no-identity", refusalGate(output()),
                        "a valid shape must pass the first gate and refuse at no-identity");
            }
        }
        assertTrue(intField(service, "getTexImageRefusals") >= 6,
                "every refusal was counted");
    }

    @Test
    void windowFallbackResolvesTheMainColourNameToTheFrameImage() throws ReflectiveOperationException {
        // The reverse record cannot place the name, but the main identity's attachment record
        // names it: the read is the game's screenshot, so the frame image answers instead of the
        // no-identity refusal.
        TextureCopyService service = new TextureCopyService(host(answers(
                "identityForColorTexture", Long.MIN_VALUE,
                "mainTargetIdentity", 0xBEEFL,
                "framebufferColorTextureName", 42)));
        assertFalse(service.facet$getTexImage(42, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L),
                "no frame target is bound, so the serve still fails downstream");
        assertEquals(1L, longField(service, "getTexImageWindowFallbacks"),
                "the fallback answered the main colour name");
        assertTrue(output().contains("FACET_GET_TEX_IMAGE_WINDOW texture=42"),
                "the window fallback prints its line");
        assertEquals("no-image", refusalGate(output()),
                "the read passed the no-identity gate - it failed later, at the missing image");

        // Control: a name the main record does not name keeps the no-identity refusal.
        this.capturedOut.reset();
        assertFalse(service.facet$getTexImage(43, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L));
        assertEquals("no-identity", refusalGate(output()),
                "some other texture is not the frame's picture");
        assertEquals(1L, longField(service, "getTexImageWindowFallbacks"),
                "the control did not spend another fallback");
    }

    @Test
    void waitForIdleAndCapacityGatesNameThemselvesInOrder() throws ReflectiveOperationException {
        GllessFrameTarget frame = frameTargetWithImage(0x1234L);
        Map<String, Object> base = answers(
                "identityForColorTexture", 0xBEEFL,
                "mainTargetIdentity", 0xBEEFL,
                "frameTarget", frame,
                "passAttachedColorImage", 0x1234L,
                "targetWidth", 100,
                "targetHeight", 100);

        TextureCopyService stalled = new TextureCopyService(host(new HashMap<>(base) {{
            put("waitForIdle", false);
        }}));
        assertFalse(stalled.facet$getTexImage(7, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L));
        assertEquals("wait-for-idle", refusalGate(output()),
                "a device that never idles refuses by name");

        this.capturedOut.reset();
        Map<String, Object> idleAnswers = new HashMap<>(base);
        idleAnswers.put("waitForIdle", true);
        TextureCopyService idle = new TextureCopyService(host(idleAnswers));
        // 100 x 100 x 4 bytes do not fit in a 16-byte pack buffer.
        assertFalse(idle.facet$getTexImage(7, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L, 16L));
        assertEquals("capacity", refusalGate(output()),
                "a pack buffer too small for the extent refuses by name");
    }

    @Test
    void extentGateNamesItselfWhenTheImageHasNoUsableExtent() throws ReflectiveOperationException {
        // The frame target's image answers, but the host reports a zero-sized target: the extent
        // lookup yields nothing the rectangle arithmetic could fit.
        GllessFrameTarget frame = frameTargetWithImage(0x1234L);
        TextureCopyService service = new TextureCopyService(host(answers(
                "identityForColorTexture", 0xBEEFL,
                "mainTargetIdentity", 0xBEEFL,
                "frameTarget", frame,
                "passAttachedColorImage", 0x1234L,
                "waitForIdle", true,
                "targetWidth", 0,
                "targetHeight", 0)));
        assertFalse(service.facet$getTexImage(7, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L));
        assertEquals("extent", refusalGate(output()),
                "an image with no usable extent refuses by name");
    }

    @Test
    void captureEntryNamesTheNoBackendRefusal() throws Exception {
        // No Vulkan backend exists in this harness, so the capture entry's own gate is the one
        // refusal the service never sees.
        Class<?> entryClass = Class.forName("org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry");
        Object entry = TestInstances.allocate(entryClass);
        Field logs = entryClass.getDeclaredField("getTexImageUnservedLogs");
        logs.setAccessible(true);
        logs.setInt(null, 0);
        try {
            java.lang.reflect.Method serve = entryClass.getDeclaredMethod(
                    "serveGetTexImage", int.class, int.class, int.class, int.class, long.class);
            serve.setAccessible(true);
            serve.invoke(entry, 0x0DE1, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L); // GL_TEXTURE_2D
            assertTrue(output().contains("FACET_GET_TEX_IMAGE_UNSERVED"),
                    "an unserved read is surfaced: " + output());
            assertTrue(output().contains("gate=no-vulkan-backend"),
                    "the no-backend case is named: " + output());

            this.capturedOut.reset();
            serve.invoke(entry, 0x0DE2, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0x1000L); // not GL_TEXTURE_2D
            assertEquals("", output(),
                    "a non-2D target is not a screenshot read and stays silent");
        } finally {
            logs.setInt(null, 0);
        }
    }

    // ---- Documented structural exception (docs/test-contracts.md) -------------

    /**
     * Structural exception: the copy-read gate and the served readback run
     * {@code readImageRectangle} on a live device, and the pixel pack buffer's capacity
     * arithmetic at the capture entry rides a real {@code GlsmBufferState} storage. The gates
     * ahead of them are executed above; this pin certifies the device-bound tail keeps its
     * refusal naming.
     */
    @Test
    void copyReadGateAndTheServeTailKeepTheirRefusalNaming() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
        int start = source.indexOf("public boolean facet$getTexImage(");
        int end = source.indexOf("private int getTexImageServes;", start);
        assertTrue(start > 0 && end > start, "facet$getTexImage body must be locatable");
        String body = source.substring(start, end);
        assertTrue(body.contains("noteGetTexImageRefusal(\"copy-read\""),
                "a null readback must still refuse by name");
        assertTrue(body.contains("getTexImageServes"),
                "a successful serve is counted beside the refusals");
    }
}
