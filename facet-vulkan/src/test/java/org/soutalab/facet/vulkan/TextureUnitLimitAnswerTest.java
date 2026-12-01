package org.soutalab.facet.vulkan;

import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The texture-unit limit family, checked without a GPU.
 * <p>
 * The answers are one story (TEXUNIT-DESIGN-2026-11-17): per stage 32, the size of the
 * {@code NativeTextureBindings} ledger; combined 64, per-stage times the two stages (vertex and
 * fragment) whose sampler descriptors the mod-program pipeline binds. The combined count is
 * asked on 0x8B4D - the value LWJGL2's GL20 assigns to
 * {@code GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS} (35661, javap-verified on the game's 2.9.4 jar).
 * GLSM sizes its sampler-object cache from the LWJGL2 constant, so the 16 this stub used to
 * return on 0x8B4D under a geometry label sized that cache to 16 and the first deferred pass
 * overflowed it (leg 10, 2026-11-17). The geometry limit's own pname (0x8C29) stays unanswered:
 * geometry is not a lowered stage.
 * <p>
 * Correction (issue #438): this test used to also pin 64 on 0x8F39, which the design had
 * mislabeled as a second spelling of the combined texture count. 0x8F39 is
 * {@code GL_MAX_COMBINED_IMAGE_UNITS_AND_FRAGMENT_OUTPUTS} - a different limit (served image
 * units plus writable fragment outputs), and it now answers that limit's own value. No
 * in-tree consumer reads 0x8F39 for texture sizing: the sampler cache sends 0x8B4D.
 */
class TextureUnitLimitAnswerTest {

    // E4-c: the monolith's facet$getInteger door is the entry's glGetIntegerv answer now;
    // the MIN_VALUE sentinel for an unanswered pname is the same convention on both sides.
    private static int getInteger(DirectGlCaptureEntry entry, int pname) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        Map<String, Integer> ids = DirectGlCaptureEntry.ids();
        IntBuffer out = MemoryUtil.memAllocInt(1);
        try {
            long[] args = new long[16];
            args[0] = pname;
            args[1] = MemoryUtil.memAddress(out);
            dispatch.invoke(entry, DirectGlCaptureEntry.row(ids.get("glGetIntegerv")), args);
            return out.get(0);
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void textureUnitLimitsAreOneStoryOnEveryPname() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        var installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previous = installed.get(null);
        DirectGlCaptureEntry entry = ctor.newInstance();
        installed.set(null, entry);
        try {
            assertEquals(32, getInteger(entry, 0x8872),
                    "GL_MAX_TEXTURE_IMAGE_UNITS - the binding ledger's size");
            assertEquals(32, getInteger(entry, 0x8B4C),
                    "GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS - the pipeline binds vertex-stage samplers too");
            assertEquals(DirectGlCaptureEntry.COMBINED_IMAGE_UNITS_AND_FRAGMENT_OUTPUTS,
                    getInteger(entry, 0x8F39),
                    "GL_MAX_COMBINED_IMAGE_UNITS_AND_FRAGMENT_OUTPUTS - not a texture count (issue #438)");
            assertEquals(8, getInteger(entry, 0x8F39),
                    "0 image units served + 8 writable fragment outputs");
            assertEquals(64, getInteger(entry, 0x8B4D),
                    "the LWJGL2 GL20 combined constant (35661) - the pname GLSM's cache sizing sends");
            assertEquals(0, getInteger(entry, 0x8C29),
                    "GL_MAX_GEOMETRY_TEXTURE_IMAGE_UNITS stays unanswered - geometry is not lowered;"
                            + " the entry's query door writes 0 for an unanswered pname (the MIN_VALUE"
                            + " sentinel stays inside getIntegerValue, never in the caller's buffer)");
        } finally {
            installed.set(null, previous);
        }
    }
}
