package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;

import java.lang.reflect.Field;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The anisotropy cap answers, checked without a GPU. {@code GL_MAX_TEXTURE_MAX_ANISOTROPY}
 * (0x84FF) was a hardcoded 1 at every query seat from the no-anisotropy era; BH-32 wired the
 * engine's intake (the recorded per-texture parameter, resolved against the device and applied
 * to samplers), and these tests pin the cap side of that path: the published device limit is
 * what is answered when the created device carries the samplerAnisotropy feature, a device
 * without the feature answers 1 whatever its limit says, no device yet answers 1, and the
 * integer and float spellings - at the capture router and through its buffer form - are one
 * value from one source ({@link GlAnisotropyCap}), so they cannot disagree.
 */
class GlAnisotropyCapContractTest {

    private static final int MAX_TEXTURE_MAX_ANISOTROPY = 0x84FF;

    private Object previousEntry;

    /** The scalar router answers through the installed capture entry, as it does in the game. */
    @BeforeEach
    void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        previousEntry = installed.get(null);
        installed.set(null, ctor.newInstance());
    }

    @AfterEach
    void restore() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previousEntry);
        GlAnisotropyCap.unpublish();
    }

    private static float askFloat(boolean asDouble) {
        if (asDouble) {
            DoubleBuffer out = MemoryUtil.memAllocDouble(1);
            try {
                DirectGlCaptureEntry.getFloats(MAX_TEXTURE_MAX_ANISOTROPY, MemoryUtil.memAddress(out), true);
                return (float) out.get(0);
            } finally {
                MemoryUtil.memFree(out);
            }
        }
        FloatBuffer out = MemoryUtil.memAllocFloat(1);
        try {
            DirectGlCaptureEntry.getFloats(MAX_TEXTURE_MAX_ANISOTROPY, MemoryUtil.memAddress(out), false);
            return out.get(0);
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void deviceWithTheFeatureAnswersItsLimitThroughEverySpelling() {
        GlAnisotropyCap.publish(true, 16.0f);
        assertEquals(16.0f, GlAnisotropyCap.maxTextureMaxAnisotropy());
        assertEquals(16, DirectGlCaptureEntry.getInteger(MAX_TEXTURE_MAX_ANISOTROPY),
                "the scalar spelling answers the device limit");
        IntBuffer out = MemoryUtil.memAllocInt(1);
        try {
            assertTrue(DirectGlCaptureEntry.getIntegers(MAX_TEXTURE_MAX_ANISOTROPY, MemoryUtil.memAddress(out)),
                    "the checked buffer form reports the pname answered");
            assertEquals(16, out.get(0), "the buffer form falls back to the same scalar answer");
        } finally {
            MemoryUtil.memFree(out);
        }
        assertEquals(16.0f, askFloat(false), "the float spelling answers the same limit");
        assertEquals(16.0f, askFloat(true), "the double spelling answers the same limit");
    }

    @Test
    void featureAbsentAnswersOneWhateverTheLimitSays() {
        GlAnisotropyCap.publish(false, 16.0f);
        assertEquals(1.0f, GlAnisotropyCap.maxTextureMaxAnisotropy(),
                "a device created without samplerAnisotropy can serve no anisotropy");
        assertEquals(1, DirectGlCaptureEntry.getInteger(MAX_TEXTURE_MAX_ANISOTROPY));
        assertEquals(1.0f, askFloat(false));
    }

    @Test
    void noDeviceYetAnswersOne() {
        // Nothing published: a query racing device creation gets the honest floor, not an
        // exception and not a promise.
        assertEquals(1.0f, GlAnisotropyCap.maxTextureMaxAnisotropy());
        assertEquals(1, DirectGlCaptureEntry.getInteger(MAX_TEXTURE_MAX_ANISOTROPY));
        assertEquals(1.0f, askFloat(false));
    }

    @Test
    void integerSpellingIsTheRoundedFloatAnswer() {
        GlAnisotropyCap.publish(true, 8.5f);
        assertEquals(8.5f, askFloat(false), "the float spelling carries the limit verbatim");
        assertEquals(9, DirectGlCaptureEntry.getInteger(MAX_TEXTURE_MAX_ANISOTROPY),
                "the integer spelling is the same answer, rounded - one source, no second value");
    }
}
