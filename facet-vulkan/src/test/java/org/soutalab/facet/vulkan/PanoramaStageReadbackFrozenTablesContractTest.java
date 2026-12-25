package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The panorama readback tables are frozen in slot/stage order: the sink sizes
 * its staging buffers and copy regions from them and labels stage lines by
 * them, so a holder rewriting an entry must not silently change which faces
 * are copied back or what a stage line claims to show. K4 must keep reading
 * back the same faces as K2 for the direct comparison.
 */
class PanoramaStageReadbackFrozenTablesContractTest {

    @Test
    void faceTablesAreExactFrozenAndEqual() {
        assertEquals(List.of(0, 2), PanoramaStageReadback.UPLOAD_READBACK_FACES);
        assertEquals(List.of(0, 2), PanoramaStageReadback.DESCRIPTOR_READBACK_FACES);
        assertEquals(PanoramaStageReadback.UPLOAD_READBACK_FACES,
                PanoramaStageReadback.DESCRIPTOR_READBACK_FACES);
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaStageReadback.UPLOAD_READBACK_FACES.set(0, 1));
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaStageReadback.UPLOAD_READBACK_FACES.add(4));
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                PanoramaStageReadback.DESCRIPTOR_READBACK_FACES::clear);
    }

    @Test
    void stageNamesAreExactFrozenAndInStageOrder() {
        assertEquals(List.of("faces", "blur", "composite"),
                PanoramaStageReadback.STAGE_NAMES);
        assertEquals(PanoramaStageReadback.STAGE_COUNT,
                PanoramaStageReadback.STAGE_NAMES.size());
        assertEquals("faces",
                PanoramaStageReadback.STAGE_NAMES.get(PanoramaStageReadback.STAGE_FACES));
        assertEquals("blur",
                PanoramaStageReadback.STAGE_NAMES.get(PanoramaStageReadback.STAGE_BLUR));
        assertEquals("composite",
                PanoramaStageReadback.STAGE_NAMES.get(PanoramaStageReadback.STAGE_COMPOSITE));
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaStageReadback.STAGE_NAMES.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaStageReadback.STAGE_NAMES.add("extra"));
        assertThrows(UnsupportedOperationException.class,
                PanoramaStageReadback.STAGE_NAMES::clear);
    }
}
