package org.soutalab.facet.shader.uniforms;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.shader.uniforms.custom.CustomUniforms;

/**
 * Device-free parity and allocation checks for the pack uniform block's hot path
 * (issue #6619): the camera/fog/fract writers and the stareval fixed-input
 * registrations must write exact std140 bytes through primitive suppliers and
 * per-state scratch carriers, without allocating fresh JOML vectors per
 * {@code writeFrame} or {@code updateAll}.
 */
class Std140UniformPackerHotPathTest {

    private static final FrameContext CTX_1 = new FrameContext(1L, 1, 0.5f);
    private static final FrameContext CTX_2 = new FrameContext(2L, 2, 0.5f);
    private static final FrameContext CTX_3 = new FrameContext(3L, 3, 0.5f);

    private static final String[][] STAREVAL_BUILTIN_PAIRS = {
            {"cameraPosition", "copyCameraPosition"},
            {"previousCameraPosition", "copyPreviousCameraPosition"},
            {"eyePosition", "copyEyePosition"},
            {"relativeEyePosition", "copyRelativeEyePosition"},
            {"cameraPositionFract", "copyCameraPositionFract"},
            {"previousCameraPositionFract", "copyPreviousCameraPositionFract"},
            {"cameraPositionInt", "copyCameraPositionInt"},
            {"previousCameraPositionInt", "copyPreviousCameraPositionInt"},
            {"eyeBrightness", "copyEyeBrightness"},
            {"eyeBrightnessSmooth", "copyEyeBrightnessSmooth"},
            {"atlasSize", "copyAtlasSize"},
    };

    /** Baseline double-precision fract(), cast to float like the writers. */
    private static float fract(double value) {
        return (float) (value - Math.floor(value));
    }

    private static float floatAt(MemorySegment ubo, PackUniformLayout layout, String field, int element) {
        int offset = layout.fieldNamed(field).orElseThrow().offsetBytes();
        return ubo.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offset + element * 4L);
    }

    private static int intAt(MemorySegment ubo, PackUniformLayout layout, String field, int element) {
        int offset = layout.fieldNamed(field).orElseThrow().offsetBytes();
        return ubo.get(ValueLayout.JAVA_INT_UNALIGNED, offset + element * 4L);
    }

    private static void assertFloatBits(MemorySegment ubo, PackUniformLayout layout, String field,
                                        int element, float expected) {
        assertEquals(Float.floatToRawIntBits(expected),
                Float.floatToRawIntBits(floatAt(ubo, layout, field, element)),
                field + "[" + element + "]");
    }

    private static void assertVec3Bits(MemorySegment ubo, PackUniformLayout layout, String field,
                                       float x, float y, float z) {
        assertFloatBits(ubo, layout, field, 0, x);
        assertFloatBits(ubo, layout, field, 1, y);
        assertFloatBits(ubo, layout, field, 2, z);
    }

    private static void assertIVec2Bits(MemorySegment ubo, PackUniformLayout layout, String field,
                                        int x, int y) {
        assertEquals(x, intAt(ubo, layout, field, 0), field + ".x");
        assertEquals(y, intAt(ubo, layout, field, 1), field + ".y");
    }

    private static void assertIVec3Bits(MemorySegment ubo, PackUniformLayout layout, String field,
                                        int x, int y, int z) {
        assertEquals(x, intAt(ubo, layout, field, 0), field + ".x");
        assertEquals(y, intAt(ubo, layout, field, 1), field + ".y");
        assertEquals(z, intAt(ubo, layout, field, 2), field + ".z");
    }

    private static void assertFieldBytesEqual(MemorySegment ubo, PackUniformLayout layout,
                                              String expectedField, String actualField) {
        PackUniformLayout.UniformField expected = layout.fieldNamed(expectedField).orElseThrow();
        PackUniformLayout.UniformField actual = layout.fieldNamed(actualField).orElseThrow();
        assertEquals(expected.sizeBytes(), actual.sizeBytes(), actualField + " size");
        assertArrayEquals(
                ubo.asSlice(expected.offsetBytes(), expected.sizeBytes()).toArray(ValueLayout.JAVA_BYTE),
                ubo.asSlice(actual.offsetBytes(), actual.sizeBytes()).toArray(ValueLayout.JAVA_BYTE),
                actualField + " against " + expectedField);
    }

    private static void assertStarevalSeatsMatch(MemorySegment ubo, PackUniformLayout layout) {
        for (String[] pair : STAREVAL_BUILTIN_PAIRS) {
            assertFieldBytesEqual(ubo, layout, pair[0], pair[1]);
        }
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");
        return accounting;
    }

    private static void mutate(ShaderFrameState state, int r) {
        state.cameraPosition.set((r % 97) - 48.5, 64.0 + (r % 13) * 0.25, -((r % 71) + 0.125));
        state.previousCameraPosition.set(-((r % 89) + 0.5), 63.25, (r % 53) + 0.1);
        state.fogColorAlpha = (r & 7) * 0.125f;
        state.eyeBrightnessBlock = r & 15;
        state.eyeBrightnessSmoothBlock = r % 240;
        state.atlasWidth = 512 + (r & 255);
        state.atlasHeight = 256 + (r & 127);
    }

    @Test
    void builtinCameraFogAndFractWritersMatchTheBaselineFormula() {
        ShaderFrameState state = new ShaderFrameState();
        state.cameraPosition.set(-12.3, 64.7, -0.125);
        state.previousCameraPosition.set(-0.5, 63.25, 100.1);
        state.fogColor.set(0.1f, 0.2f, 0.3f);
        state.fogColorAlpha = 0.65f;
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            packer.writeFrame(ubo, CTX_1, state);
            assertVec3Bits(ubo, layout, "cameraPosition",
                    (float) state.cameraPosition.x, (float) state.cameraPosition.y,
                    (float) state.cameraPosition.z);
            assertVec3Bits(ubo, layout, "previousCameraPosition",
                    (float) state.previousCameraPosition.x, (float) state.previousCameraPosition.y,
                    (float) state.previousCameraPosition.z);
            assertVec3Bits(ubo, layout, "eyePosition",
                    (float) state.cameraPosition.x, (float) state.cameraPosition.y,
                    (float) state.cameraPosition.z);
            assertVec3Bits(ubo, layout, "cameraPositionFract",
                    fract(state.cameraPosition.x), fract(state.cameraPosition.y),
                    fract(state.cameraPosition.z));
            assertVec3Bits(ubo, layout, "previousCameraPositionFract",
                    fract(state.previousCameraPosition.x), fract(state.previousCameraPosition.y),
                    fract(state.previousCameraPosition.z));
            assertVec3Bits(ubo, layout, "relativeEyePosition",
                    fract(state.cameraPosition.x), fract(state.cameraPosition.y),
                    fract(state.cameraPosition.z));
            assertVec3Bits(ubo, layout, "iris_FogColor",
                    state.fogColor.x, state.fogColor.y, state.fogColor.z);
            assertFloatBits(ubo, layout, "iris_FogColor", 3, state.fogColorAlpha);
        }
    }

    @Test
    void starevalFixedInputsMatchBuiltinsAcrossStateUpdates() {
        ShaderFrameState state = new ShaderFrameState();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("vec3", "copyCameraPosition", "cameraPosition", true);
        builder.addVariable("vec3", "copyPreviousCameraPosition", "previousCameraPosition", true);
        builder.addVariable("vec3", "copyEyePosition", "eyePosition", true);
        builder.addVariable("vec3", "copyRelativeEyePosition", "relativeEyePosition", true);
        builder.addVariable("vec3", "copyCameraPositionFract", "cameraPositionFract", true);
        builder.addVariable("vec3", "copyPreviousCameraPositionFract",
                "previousCameraPositionFract", true);
        builder.addVariable("ivec3", "copyCameraPositionInt", "cameraPositionInt", true);
        builder.addVariable("ivec3", "copyPreviousCameraPositionInt",
                "previousCameraPositionInt", true);
        builder.addVariable("ivec2", "copyEyeBrightness", "eyeBrightness", true);
        builder.addVariable("ivec2", "copyEyeBrightnessSmooth", "eyeBrightnessSmooth", true);
        builder.addVariable("ivec2", "copyAtlasSize", "atlasSize", true);

        Std140UniformPacker packer = Std140UniformPacker.buildStandard(builder, state);
        assertNotNull(packer.customUniforms());
        assertTrue(packer.customUniforms().getDroppedVariableNames().isEmpty(),
                () -> "dropped: " + packer.customUniforms().getDroppedVariableNames());
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());

            state.cameraPosition.set(-12.25, 64.5, -3.75);
            state.previousCameraPosition.set(-0.5, 63.25, 100.0);
            state.eyeBrightnessBlock = 3;
            state.eyeBrightnessSky = 240;
            state.eyeBrightnessSmoothBlock = 37.0f;
            state.eyeBrightnessSmoothSky = 240.0f;
            state.atlasWidth = 1024;
            state.atlasHeight = 512;
            packer.writeFrame(ubo, CTX_1, state);
            assertStarevalSeatsMatch(ubo, layout);
            assertVec3Bits(ubo, layout, "cameraPosition", -12.25f, 64.5f, -3.75f);
            assertVec3Bits(ubo, layout, "cameraPositionFract", 0.75f, 0.5f, 0.25f);
            assertVec3Bits(ubo, layout, "previousCameraPositionFract", 0.5f, 0.25f, 0.0f);
            assertVec3Bits(ubo, layout, "relativeEyePosition", 0.75f, 0.5f, 0.25f);
            assertIVec3Bits(ubo, layout, "cameraPositionInt", -13, 64, -4);
            assertIVec3Bits(ubo, layout, "previousCameraPositionInt", -1, 63, 100);
            assertIVec2Bits(ubo, layout, "eyeBrightness", 3, 240);
            assertIVec2Bits(ubo, layout, "eyeBrightnessSmooth", 37, 240);
            assertIVec2Bits(ubo, layout, "atlasSize", 1024, 512);

            // Non-dyadic negative values exercise the double-precision fract() before
            // the float cast and prove the reused scratch carriers pick up every update.
            state.cameraPosition.set(-12.3, 64.7, -0.125);
            state.previousCameraPosition.set(-0.5, 63.25, 100.1);
            state.eyeBrightnessBlock = 15;
            state.eyeBrightnessSmoothBlock = 240.0f;
            state.atlasWidth = 2048;
            state.atlasHeight = 1024;
            packer.writeFrame(ubo, CTX_2, state);
            assertStarevalSeatsMatch(ubo, layout);
            assertVec3Bits(ubo, layout, "cameraPositionFract",
                    fract(state.cameraPosition.x), fract(state.cameraPosition.y),
                    fract(state.cameraPosition.z));
            assertVec3Bits(ubo, layout, "previousCameraPositionFract",
                    fract(state.previousCameraPosition.x), fract(state.previousCameraPosition.y),
                    fract(state.previousCameraPosition.z));
            assertVec3Bits(ubo, layout, "relativeEyePosition",
                    fract(state.cameraPosition.x), fract(state.cameraPosition.y),
                    fract(state.cameraPosition.z));
            assertIVec3Bits(ubo, layout, "cameraPositionInt", -13, 64, -1);
            assertIVec3Bits(ubo, layout, "previousCameraPositionInt", -1, 63, 100);
            assertIVec2Bits(ubo, layout, "eyeBrightness", 15, 240);
            assertIVec2Bits(ubo, layout, "eyeBrightnessSmooth", 240, 240);
            assertIVec2Bits(ubo, layout, "atlasSize", 2048, 1024);

            // Zero positions and zero extents keep the zero/floor-fract semantics.
            state.cameraPosition.set(0.0, 0.0, 0.0);
            state.previousCameraPosition.set(0.0, 0.0, 0.0);
            state.eyeBrightnessBlock = 0;
            state.eyeBrightnessSky = 0;
            state.atlasWidth = 0;
            state.atlasHeight = 0;
            packer.writeFrame(ubo, CTX_3, state);
            assertStarevalSeatsMatch(ubo, layout);
            assertVec3Bits(ubo, layout, "cameraPosition", 0.0f, 0.0f, 0.0f);
            assertVec3Bits(ubo, layout, "cameraPositionFract", 0.0f, 0.0f, 0.0f);
            assertIVec3Bits(ubo, layout, "cameraPositionInt", 0, 0, 0);
            assertIVec3Bits(ubo, layout, "previousCameraPositionInt", 0, 0, 0);
            assertIVec2Bits(ubo, layout, "eyeBrightness", 0, 0);
            assertIVec2Bits(ubo, layout, "atlasSize", 0, 0);
        }
    }

    @Test
    void writeFrameDoesNotAllocateForBuiltinWriters() {
        com.sun.management.ThreadMXBean accounting = allocationBean();
        ShaderFrameState state = new ShaderFrameState();
        state.fogColorAlpha = 0.65f;
        Std140UniformPacker packer = Std140UniformPacker.buildStandard(null, state);
        PackUniformLayout layout = packer.layout();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment ubo = arena.allocate(layout.blockSizeBytes());
            for (int r = 0; r < 5_000; r++) {
                mutate(state, r);
                packer.writeFrame(ubo, CTX_1, state);
            }
            long thread = Thread.currentThread().threadId();
            int rounds = 100_000;
            long before = accounting.getThreadAllocatedBytes(thread);
            for (int r = 0; r < rounds; r++) {
                mutate(state, r);
                packer.writeFrame(ubo, CTX_1, state);
            }
            long allocated = accounting.getThreadAllocatedBytes(thread) - before;

            // Before the change every write allocated seven JOML vectors (camera,
            // previous camera, eye, three fracts and iris_FogColor) - well over 10 MB here.
            assertTrue(allocated < 64 * 1024,
                    "writeFrame allocated " + allocated + " bytes over " + rounds + " rounds");
            assertVec3Bits(ubo, layout, "cameraPosition",
                    (float) state.cameraPosition.x, (float) state.cameraPosition.y,
                    (float) state.cameraPosition.z);
            assertFloatBits(ubo, layout, "iris_FogColor", 3, state.fogColorAlpha);
        }
    }

    @Test
    void updateAllDoesNotAllocateForStarevalFixedInputs() {
        com.sun.management.ThreadMXBean accounting = allocationBean();
        ShaderFrameState state = new ShaderFrameState();
        Std140UniformPacker packer =
                Std140UniformPacker.buildStandard(new CustomUniforms.Builder(), state);
        CustomUniforms custom = packer.customUniforms();
        assertNotNull(custom);
        // Warm up the input table's suppliers and update loops before measuring.
        for (int r = 0; r < 5_000; r++) {
            mutate(state, r);
            custom.updateAll();
        }
        long thread = Thread.currentThread().threadId();
        int rounds = 50_000;
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int r = 0; r < rounds; r++) {
            mutate(state, r);
            custom.updateAll();
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        // Before the change every updateAll allocated four Vector3d, three Vector2i,
        // two Vector3i and two Vector3f carriers for the converted fixed inputs.
        assertTrue(allocated < 64 * 1024,
                "updateAll allocated " + allocated + " bytes over " + rounds + " rounds");
    }
}
