package org.soutalab.facet.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.GlAnisotropyCap;

import java.lang.reflect.Field;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The GL-less hint's own {@code glGetIntegerv} answer for
 * {@code GL_MAX_TEXTURE_MAX_ANISOTROPY} (0x84FF). The hint's fallback switch is the
 * pre-provider window - before the capture entry is installed it answers from its own
 * table - and that table hardcoded 1 from the no-anisotropy era. These tests pin the
 * replacement contract: the pre-provider window honestly answers 1 (no device has
 * published, so nothing can be sampled yet), and once a device has published, the value
 * that flows through the hint is the capture router's published cap
 * ({@link GlAnisotropyCap}), so the hint and the router never tell two stories.
 */
class FacetGllessHintAnisotropyCapTest {

    private static final int MAX_TEXTURE_MAX_ANISOTROPY = 0x84FF;

    private Object previousEntry;

    @BeforeEach
    void captureInstalled() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        previousEntry = installed.get(null);
    }

    @AfterEach
    void restore() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previousEntry);
        Field snapshot = GlAnisotropyCap.class.getDeclaredField("snapshot");
        snapshot.setAccessible(true);
        snapshot.set(null, null);
    }

    private static void setInstalled(Object entry) throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, entry);
    }

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        setInstalled(ctor.newInstance());
    }

    private static int askHint() {
        IntBuffer out = MemoryUtil.memAllocInt(1);
        try {
            FacetGllessHint.glGetIntegerv(MAX_TEXTURE_MAX_ANISOTROPY, MemoryUtil.memAddress(out));
            return out.get(0);
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void preProviderWindowAnswersOne() throws Exception {
        setInstalled(null);
        assertEquals(1, askHint(),
                "no capture entry and no published device: the hint's own seat answers the honest floor");
    }

    @Test
    void publishedDeviceCapFlowsThroughTheHint() throws Exception {
        installEntry();
        GlAnisotropyCap.publish(true, 16.0f);
        assertEquals(16, askHint(), "the delegated answer is the published device limit");
        GlAnisotropyCap.publish(false, 16.0f);
        assertEquals(1, askHint(), "a device without the feature answers 1 through the hint too");
    }
}
