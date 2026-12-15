package org.soutalab.facet.shader.uniforms.custom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import org.joml.Matrix4f;
import org.joml.Vector2i;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.UniformUpdateFrequency;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.uniforms.custom.cached.CachedUniform;

/**
 * The stareval fixed inputs of vector and matrix type (the builtin inputs every pack with
 * custom uniforms registers: the ten gbuffer/shadow matrices, the celestial and fog
 * vectors, the camera split forms) convert their source value on every per-frame update.
 * The converting suppliers used to allocate a fresh JOML object per update only for the
 * cached uniform to compare it and copy it into its own storage. The contract here: every
 * input still caches exactly the source's value - including the defined values for a null
 * source (zero vectors, the identity matrix) and a short float array - the cached value
 * follows the source across updates, and repeated updates no longer allocate. Every
 * assertion runs the production holder's update and write paths.
 */
class CustomUniformFixedInputScratchTest {

    private static final UniformUpdateFrequency PER_FRAME = UniformUpdateFrequency.PER_FRAME;

    /** Live sources, mutated in place between updates the way the frame-state feeder does. */
    private final Vector2i eye = new Vector2i(3, 240);
    private final Vector3f sun = new Vector3f(1.0f, 100.0f, -2.0f);
    private final Vector3i camInt = new Vector3i(10, 64, -23);
    private final Vector4f fog4 = new Vector4f(0.5f, 0.6f, 0.7f, 0.8f);
    private final Vector3d camera = new Vector3d(10.5, 64.25, -22.75);
    private final Vector4f bolt = new Vector4f(3.0f, 70.0f, -5.0f, 1.0f);
    private final float[] params = {9.0f, 8.0f, 7.0f, 6.0f};
    private final Matrix4f modelView = new Matrix4f().translate(1.0f, 2.0f, 3.0f);

    private CustomUniformFixedInputUniformsHolder liveHolder() {
        CustomUniformFixedInputUniformsHolder.Builder b = new CustomUniformFixedInputUniformsHolder.Builder();
        b.uniform2i(PER_FRAME, "eye", () -> eye);
        b.uniform3f(PER_FRAME, "sun", () -> sun);
        b.uniform3i(PER_FRAME, "camInt", () -> camInt);
        b.uniformTruncated3f(PER_FRAME, "fog3", () -> fog4);
        b.uniform3d(PER_FRAME, "camera", () -> camera);
        b.uniform4f(PER_FRAME, "bolt", () -> bolt);
        b.uniform4fArray(PER_FRAME, "params", () -> params);
        b.uniformMatrix(PER_FRAME, "modelView", () -> modelView);
        return b.build();
    }

    private static Object cached(CustomUniformFixedInputUniformsHolder holder, String name) {
        FunctionReturn r = new FunctionReturn();
        holder.get(name).writeTo(r);
        return r.objectReturn;
    }

    private void assertCachedMatchesSources(CustomUniformFixedInputUniformsHolder h, String when) {
        assertEquals(eye, cached(h, "eye"), when + ": ivec2");
        assertEquals(sun, cached(h, "sun"), when + ": vec3");
        assertEquals(camInt, cached(h, "camInt"), when + ": ivec3");
        assertEquals(new Vector3f(fog4.x, fog4.y, fog4.z), cached(h, "fog3"), when + ": truncated vec3");
        assertEquals(new Vector3f((float) camera.x, (float) camera.y, (float) camera.z),
                cached(h, "camera"), when + ": dvec3 as vec3");
        assertEquals(bolt, cached(h, "bolt"), when + ": vec4");
        assertEquals(new Vector4f(params[0], params[1], params[2], params[3]), cached(h, "params"),
                when + ": float[4] as vec4");
        assertEquals(modelView, cached(h, "modelView"), when + ": mat4");
    }

    @Test
    void cachedValuesFollowTheSourcesAcrossUpdates() {
        CustomUniformFixedInputUniformsHolder h = liveHolder();
        h.updateAll();
        assertCachedMatchesSources(h, "first update");

        eye.set(15, 0);
        sun.set(-4.0f, 30.0f, 8.0f);
        camInt.set(-1, 2, 3);
        fog4.set(0.1f, 0.2f, 0.3f, 0.4f);
        camera.set(-100.125, 5.5, 7.75);
        bolt.set(0.0f, 0.0f, 0.0f, 0.0f);
        params[2] = -1.5f;
        modelView.rotateY(0.75f);
        h.updateAll();
        assertCachedMatchesSources(h, "second update");

        // A third update with unchanged sources keeps the same values.
        h.updateAll();
        assertCachedMatchesSources(h, "unchanged update");
    }

    @Test
    void cachedStd140BytesMatchTheSourceAfterMutation() {
        CustomUniformFixedInputUniformsHolder h = liveHolder();
        h.updateAll();
        modelView.identity().scale(2.0f).translate(5.0f, -6.0f, 7.0f);
        h.updateAll();
        float[] expected = modelView.get(new float[16]);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment block = arena.allocate(64);
            h.get("modelView").writeStd140(block, 0);
            for (int i = 0; i < 16; i++) {
                assertEquals(Float.floatToRawIntBits(expected[i]),
                        Float.floatToRawIntBits(block.get(ValueLayout.JAVA_FLOAT_UNALIGNED, i * 4L)),
                        "mat4 element " + i);
            }
        }
    }

    @Test
    void nullAndShortSourcesCacheTheDefinedDefaults() {
        CustomUniformFixedInputUniformsHolder.Builder b = new CustomUniformFixedInputUniformsHolder.Builder();
        Vector3f[] sunRef = {new Vector3f(1.0f, 2.0f, 3.0f)};
        Matrix4f[] matRef = {new Matrix4f().translate(4.0f, 5.0f, 6.0f)};
        float[][] arrRef = {{1.0f, 2.0f, 3.0f, 4.0f}};
        b.uniform2i(PER_FRAME, "eye", () -> null);
        b.uniform3f(PER_FRAME, "sun", () -> sunRef[0]);
        b.uniform3i(PER_FRAME, "camInt", () -> null);
        b.uniformTruncated3f(PER_FRAME, "fog3", () -> null);
        b.uniform3d(PER_FRAME, "camera", () -> null);
        b.uniform4f(PER_FRAME, "bolt", () -> null);
        b.uniform4fArray(PER_FRAME, "params", () -> arrRef[0]);
        b.uniformMatrix(PER_FRAME, "modelView", () -> matRef[0]);
        CustomUniformFixedInputUniformsHolder h = b.build();

        h.updateAll();
        assertEquals(new Vector2i(), cached(h, "eye"));
        assertEquals(new Vector3i(), cached(h, "camInt"));
        assertEquals(new Vector3f(), cached(h, "fog3"));
        assertEquals(new Vector3f(), cached(h, "camera"));
        assertEquals(new Vector4f(), cached(h, "bolt"));
        assertEquals(new Vector3f(1.0f, 2.0f, 3.0f), cached(h, "sun"));
        assertEquals(new Vector4f(1.0f, 2.0f, 3.0f, 4.0f), cached(h, "params"));
        assertEquals(new Matrix4f().translate(4.0f, 5.0f, 6.0f), cached(h, "modelView"));

        // A source that goes null after a non-null value: the vector reads zero and the
        // matrix the identity, exactly the values a freshly constructed object held.
        sunRef[0] = null;
        matRef[0] = null;
        arrRef[0] = new float[] {1.0f, 2.0f};
        h.updateAll();
        assertEquals(new Vector3f(), cached(h, "sun"));
        assertEquals(new Vector4f(), cached(h, "params"));
        assertEquals(new Matrix4f(), cached(h, "modelView"));
        assertEquals(new Matrix4f().properties(), ((Matrix4f) cached(h, "modelView")).properties(),
                "identity properties as a fresh matrix carries");
    }

    @Test
    void repeatedUpdatesDoNotAllocatePerUpdate() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        CustomUniformFixedInputUniformsHolder h = liveHolder();
        String[] names = {"eye", "sun", "camInt", "fog3", "camera", "bolt", "params", "modelView"};
        CachedUniform[] inputs = new CachedUniform[names.length];
        for (int i = 0; i < names.length; i++) {
            inputs[i] = h.get(names[i]);
        }

        int rounds = 100_000;
        for (int r = 0; r < rounds; r++) {
            mutate(r);
            for (CachedUniform input : inputs) {
                input.update();
            }
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int r = 0; r < rounds; r++) {
            mutate(r);
            for (CachedUniform input : inputs) {
                input.update();
            }
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        assertCachedMatchesSources(h, "after the measured rounds");
        // Before the change every round allocated one JOML object per input (a Matrix4f,
        // two Vector4f, three Vector3f, a Vector3i and a Vector2i) - over 20 MB here.
        assertTrue(allocated < 64 * 1024,
                "fixed input updates allocated " + allocated + " bytes over " + rounds + " rounds");
    }

    private void mutate(int r) {
        eye.x = r & 255;
        sun.y = r;
        camInt.z = -r;
        fog4.w = r * 0.5f;
        camera.x = r * 0.25;
        bolt.x = r;
        params[1] = r;
        modelView.m30(r);
    }
}
