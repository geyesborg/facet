package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.soutalab.celtium.vulkan.SelectionMatrixDump.Point;
import org.soutalab.celtium.vulkan.SelectionMatrixDump.Sample;
import org.soutalab.celtium.vulkan.SelectionMatrixDump.Selection;
import org.soutalab.celtium.vulkan.SelectionMatrixDump.Terrain;
import org.soutalab.celtium.vulkan.SelectionMatrixDump.Viewport;

class SelectionMatrixDumpTest {
    private static final Viewport TERRAIN_VIEWPORT = new Viewport(0, 0, 100, 200);
    private static final Sample SAMPLE =
            new Sample(new Selection(-1, 16, 0, -1.0, 16.0, 0.0), new Point(-0.002f, -0.002f, -0.002f));

    private static float[] matrix(float x, float y, float w) {
        return new float[]{1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, x, y, 0, w};
    }

    private static ByteBuffer lineRecord() {
        ByteBuffer push = ByteBuffer.allocate(80).order(ByteOrder.LITTLE_ENDIAN);
        // A non-unit W detects a missing perspective divide. Different X/Y
        // translation and viewport origins detect swapping the axes or matrices.
        push.asFloatBuffer().put(matrix(0.5f, -0.5f, 2.0f));
        push.putLong(64, 0x123456789abcdefL).position(64).limit(76);
        return push;
    }

    private static Terrain terrain(float[] matrix) {
        return new Terrain(matrix, -1, 1, 0, 15.5f, 0, 0, TERRAIN_VIEWPORT);
    }

    @Test
    void disabledDoesNotTouchDrawBytesOrReadNativeVertices() {
        List<String> output = new ArrayList<>();
        SelectionMatrixDump dump = new SelectionMatrixDump(false, output::add);
        ByteBuffer push = lineRecord();
        byte[] baseline = push.array().clone();
        dump.noteTerrain(12, terrain(matrix(0, 0, 1)));
        dump.noteAccepted(12, null, 0L);
        dump.noteAccepted(12, null, SAMPLE);
        dump.noteDraw(12, null, push, 10, 20, 100, 200);

        assertArrayEquals(baseline, push.array());
        assertEquals(64, push.position());
        assertEquals(76, push.limit());
        assertEquals(ByteOrder.LITTLE_ENDIAN, push.order());
        assertTrue(output.isEmpty());
    }

    @Test
    void pairsMatricesAndEightCorrespondingCornersInOneFrameRow() {
        List<String> output = new ArrayList<>();
        SelectionMatrixDump dump = new SelectionMatrixDump(true, output::add);
        float[] terrainMatrix = matrix(0.25f, 0, 1);
        dump.noteTerrain(12, terrain(terrainMatrix));
        terrainMatrix[12] = 12345; // A later prepare cannot rewrite this frame's copy.
        dump.noteAccepted(12, null, SAMPLE);
        ByteBuffer push = lineRecord();
        byte[] baseline = push.array().clone();
        dump.noteDraw(12, null, push, 10, 20, 100, 200);
        dump.noteDraw(12, null, push, 10, 20, 100, 200);

        assertEquals(1, output.size());
        String row = output.getFirst();
        assertTrue(row.startsWith("[Celtium] CELTIUM_SELECTION_MATRIX frame=12 block=(-1,16,0)"));
        assertTrue(row.contains(" lineMvp=["));
        assertTrue(row.contains(" terrainVp=["));
        assertTrue(row.contains(" corner=0 lineInput=(0.0,0.0,0.0) terrainInput=(-0.5,0.0,0.0)"
                + " line={ndc=(0.25,-0.25,0.0),w=2.0,window=(72.5,95.0,0.0)}"
                + " terrain={ndc=(-0.25,0.0,0.0),w=1.0,window=(37.5,100.0,0.0)} deltaPx=(35.0,-5.0)"));
        assertEquals(8, row.split(" corner=", -1).length - 1);
        assertTrue(row.contains(" corner=7 lineInput=(1.0,1.0,1.0) terrainInput=(0.5,1.0,1.0)"));
        assertTrue(row.contains(" emittedMinInput=(-0.002,-0.002,-0.002)"));
        assertArrayEquals(baseline, push.array());
        assertEquals(64, push.position());
        assertEquals(76, push.limit());
    }

    @Test
    void previousFrameTerrainOrLineCannotBeReused() {
        List<String> output = new ArrayList<>();
        SelectionMatrixDump dump = new SelectionMatrixDump(true, output::add);
        dump.noteTerrain(12, terrain(matrix(0, 0, 1)));
        dump.noteAccepted(12, null, SAMPLE);
        dump.noteTerrain(13, terrain(matrix(0, 0, 1)));
        dump.noteDraw(13, null, lineRecord(), 0, 0, 100, 200);
        assertTrue(output.isEmpty());

        dump.noteAccepted(14, null, SAMPLE);
        dump.noteDraw(14, null, lineRecord(), 0, 0, 100, 200);
        assertEquals(List.of("[Celtium] CELTIUM_SELECTION_MATRIX_MISSING frame=14 missing=terrain"), output);
    }
}
