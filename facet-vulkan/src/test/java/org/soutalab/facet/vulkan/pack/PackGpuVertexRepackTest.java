/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.GlVertexLayout;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PackGpuVertexRepackTest {

    @Test
    void semanticOrdinalMappingCoversAllNamesAndLocations() {
        assertEquals(PackGpuVertexRepack.SEM_POSITION,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, -1)));
        assertEquals(PackGpuVertexRepack.SEM_POSITION,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 3, PackVertexRepack.Scalar.FLOAT, 0)));
        assertEquals(PackGpuVertexRepack.SEM_COLOR,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 4, PackVertexRepack.Scalar.FLOAT, 1)));
        assertEquals(PackGpuVertexRepack.SEM_TEXCOORD,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 2, PackVertexRepack.Scalar.FLOAT, 2)));
        assertEquals(PackGpuVertexRepack.SEM_LIGHTMAP,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 2, PackVertexRepack.Scalar.FLOAT, 3)));
        assertEquals(PackGpuVertexRepack.SEM_NORMAL,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 3, PackVertexRepack.Scalar.FLOAT, 4)));
        assertEquals(PackGpuVertexRepack.SEM_MID_TEXCOORD,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 2, PackVertexRepack.Scalar.FLOAT, 5)));
        assertEquals(PackGpuVertexRepack.SEM_ENTITY_ID,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 4, PackVertexRepack.Scalar.SINT, 6)));
        assertEquals(PackGpuVertexRepack.SEM_ENTITY_INFO,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 4, PackVertexRepack.Scalar.FLOAT, 10)));
        assertEquals(PackGpuVertexRepack.SEM_TANGENT,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("", 4, PackVertexRepack.Scalar.FLOAT, 13)));
        assertEquals(PackGpuVertexRepack.SEM_UNKNOWN,
                PackGpuVertexRepack.resolveSemanticOrdinal(
                        new PackVertexRepack.Attribute("custom_unknown", 4, PackVertexRepack.Scalar.FLOAT, 99)));
    }

    @Test
    void writeJobEncodesAllFieldsAndDefaultsCorrectly() {
        var attrs = List.of(
                new PackVertexRepack.Attribute("iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0),
                new PackVertexRepack.Attribute("mc_Entity", 4, PackVertexRepack.Scalar.SINT, 6),
                new PackVertexRepack.Attribute("at_tangent", 4, PackVertexRepack.Scalar.FLOAT, 13)
        );
        var constants = new PackVertexRepack.DrawConstants(
                new float[]{0.25f, 0.5f, 0.75f}, // 3-comp color -> alpha must default to 1.0f
                new float[]{0.1f, 0.2f},
                new float[]{240.0f, 160.0f}
        );
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(PackGpuVertexRepack.JOB_STRIDE_BYTES);
            PackGpuVertexRepack.writeJob(seg, 0L, 12, 34, 12028, 18042, 8,
                    PackVertexRepack.GL_QUADS, 10050, 11, attrs, constants);

            assertEquals(12, seg.get(ValueLayout.JAVA_INT, 0));
            assertEquals(34, seg.get(ValueLayout.JAVA_INT, 4));
            assertEquals(12028, seg.get(ValueLayout.JAVA_INT, 8));
            assertEquals(18042, seg.get(ValueLayout.JAVA_INT, 12));
            assertEquals(8, seg.get(ValueLayout.JAVA_INT, 16));
            assertEquals(PackVertexRepack.GL_QUADS, seg.get(ValueLayout.JAVA_INT, 20));
            assertEquals(10050, seg.get(ValueLayout.JAVA_INT, 24));
            assertEquals(11, seg.get(ValueLayout.JAVA_INT, 28));
            assertEquals(3, seg.get(ValueLayout.JAVA_INT, 32));

            // 3-component constColor gets alpha = 1.0f
            assertEquals(0.25f, seg.get(ValueLayout.JAVA_FLOAT, 48));
            assertEquals(0.5f, seg.get(ValueLayout.JAVA_FLOAT, 52));
            assertEquals(0.75f, seg.get(ValueLayout.JAVA_FLOAT, 56));
            assertEquals(1.0f, seg.get(ValueLayout.JAVA_FLOAT, 60));

            // constTexCoord w = 1.0f
            assertEquals(0.1f, seg.get(ValueLayout.JAVA_FLOAT, 64));
            assertEquals(0.2f, seg.get(ValueLayout.JAVA_FLOAT, 68));
            assertEquals(0.0f, seg.get(ValueLayout.JAVA_FLOAT, 72));
            assertEquals(1.0f, seg.get(ValueLayout.JAVA_FLOAT, 76));

            // constLightmap w = 1.0f
            assertEquals(240.0f, seg.get(ValueLayout.JAVA_FLOAT, 80));
            assertEquals(160.0f, seg.get(ValueLayout.JAVA_FLOAT, 84));
            assertEquals(0.0f, seg.get(ValueLayout.JAVA_FLOAT, 88));
            assertEquals(1.0f, seg.get(ValueLayout.JAVA_FLOAT, 92));

            // attrMeta
            assertEquals((PackGpuVertexRepack.SEM_POSITION << 8) | (PackGpuVertexRepack.SCALAR_FLOAT << 4) | 3,
                    seg.get(ValueLayout.JAVA_INT, 96));
            assertEquals((PackGpuVertexRepack.SEM_ENTITY_ID << 8) | (PackGpuVertexRepack.SCALAR_SINT << 4) | 4,
                    seg.get(ValueLayout.JAVA_INT, 100));
            assertEquals((PackGpuVertexRepack.SEM_TANGENT << 8) | (PackGpuVertexRepack.SCALAR_FLOAT << 4) | 4,
                    seg.get(ValueLayout.JAVA_INT, 104));
        }
    }

    @Test
    void allSupportedGlVertexLayoutsAreWordAligned() {
        int[] ids = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13};
        for (int id : ids) {
            GlVertexLayout.Layout layout = GlVertexLayout.layout(id);
            assertNotNull(layout, "layout " + id + " must exist");
            assertEquals(0, layout.strideBytes() % 4, "layout " + id + " stride must be 4-byte aligned");
            for (GlVertexLayout.FieldSpec spec : layout.fields()) {
                assertEquals(0, spec.offsetBytes() % 4,
                        "layout " + id + " field " + spec.field() + " must be 4-byte aligned");
            }
        }
    }
}
