package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.shader.parsing.SmoothFloat;
import org.soutalab.facet.shader.shaderpack.CommentDirective;
import org.soutalab.facet.shader.shaderpack.CommentDirectiveParser;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainDrawStage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round2VulkanTest {

    @Test
    void opaqueFrontToBackBucketSortDoesNotOverflowAtHugeDistances() throws Exception {
        TerrainDrawStage stage = TestInstances.allocate(TerrainDrawStage.class);
        SectionDesc far = new SectionDesc(1_000_000, 0, 1_000_000, 0, 0L, 0L, 1, 0, 0, -1, -1);
        SectionDesc near = new SectionDesc(0, 0, 0, 0, 0L, 0L, 1, 0, 0, -1, -1);

        setField(stage, "cacheDescs", new SectionDesc[]{far, near});
        setField(stage, "opaqueOrder", new int[16]);
        setField(stage, "opaqueOrderScratch", new int[16]);
        setField(stage, "opaqueBucketCounts", new int[128]);
        setField(stage, "opaqueBucketOffsets", new int[128]);

        Method sort = TerrainDrawStage.class.getDeclaredMethod("buildOpaqueFrontToBackOrder", CameraPose.class, int.class);
        sort.setAccessible(true);
        // Far away pose: dSq > 8.8e12 previously overflowed 64 + (int)((dSq - 16384)/4096) to negative
        CameraPose farPose = new CameraPose(-10_000_000.0, 64.0, -10_000_000.0, 0f, 0f);
        sort.invoke(stage, farPose, 2);

        Field orderField = TerrainDrawStage.class.getDeclaredField("opaqueOrder");
        orderField.setAccessible(true);
        int[] order = (int[]) orderField.get(stage);
        assertEquals(1, order[0] + order[1], "Both section indices 0 and 1 must appear in opaqueOrder");
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    @Test
    void smoothFloatTreatsNegativeAndNaNHalfLifeAsInstantSnap() {
        SmoothFloat smooth = new SmoothFloat();
        assertEquals(1.0f, smooth.updateAndGet(1.0f, 1.0f, 1.0f));
        float negUp = smooth.updateAndGet(5.0f, -2.0f, 1.0f);
        assertEquals(5.0f, negUp, "Negative halfLifeUp must snap instead of diverging");
        float negDown = smooth.updateAndGet(2.0f, 1.0f, -3.0f);
        assertEquals(2.0f, negDown, "Negative halfLifeDown must snap instead of diverging");
        float nanUp = smooth.updateAndGet(10.0f, Float.NaN, 1.0f);
        assertTrue(Float.isFinite(nanUp) && nanUp == 10.0f, "NaN halfLifeUp must snap instead of producing NaN");
    }

    @Test
    void commentDirectiveParserSkipsTrailingNonDirectiveMention() {
        String source = """
                /* DRAWBUFFERS:012 */
                // Note: DRAWBUFFERS: is declared above for deferred lighting
                void main() {}
                """;
        Optional<CommentDirective> found = CommentDirectiveParser.findDirective(
                source, CommentDirective.Type.DRAWBUFFERS);
        assertTrue(found.isPresent(), "Valid /* DRAWBUFFERS:012 */ must not be hidden by trailing prose");
        assertEquals("012", found.get().getDirective());
    }

    @Test
    void directGlReadPixelsTransferBytesUsesCorrectOpenGlConstants() throws Exception {
        Class<?> ctrl = Class.forName("org.soutalab.facet.glcompat.backend.DirectGlFramebufferController");
        Method m = ctrl.getDeclaredMethod("readPixelsTransferBytes", int.class, int.class, int.class, int.class);
        m.setAccessible(true);

        // GL_RED (0x1903) + GL_UNSIGNED_BYTE (0x1401) -> 1 byte/px
        assertEquals(16L, (long) m.invoke(null, 4, 4, 0x1903, 0x1401));
        // GL_RG (0x8227) + GL_UNSIGNED_BYTE (0x1401) -> 2 bytes/px
        assertEquals(32L, (long) m.invoke(null, 4, 4, 0x8227, 0x1401));
        // GL_LUMINANCE_ALPHA (0x190A) + GL_UNSIGNED_BYTE (0x1401) -> 2 bytes/px
        assertEquals(32L, (long) m.invoke(null, 4, 4, 0x190A, 0x1401));
        // GL_STENCIL_INDEX (0x1901) + GL_UNSIGNED_BYTE (0x1401) -> 1 byte/px
        assertEquals(16L, (long) m.invoke(null, 4, 4, 0x1901, 0x1401));
        // GL_UNSIGNED_SHORT_5_6_5 (0x8363) -> 2 bytes/px
        assertEquals(32L, (long) m.invoke(null, 4, 4, 0x1907, 0x8363));
        // GL_UNSIGNED_INT_10_10_10_2 (0x8036) and GL_UNSIGNED_INT_2_10_10_10_REV (0x8368) -> 4 bytes/px
        assertEquals(64L, (long) m.invoke(null, 4, 4, 0x1908, 0x8036));
        assertEquals(64L, (long) m.invoke(null, 4, 4, 0x1908, 0x8368));
    }
}
