package org.soutalab.celtium.glcompat.ffp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The FfpMatrixDump frame clock: {@link ShaderManager#endFrame()} is the advance the
 * frame loop was wired to call (EntityRendererMixin's frame-end bracket; the call site
 * itself is pinned in source form by MatrixEntryWiringTest). Without a caller the
 * dump's frame number never left 0 and its Frame window could only ever match the
 * process's first frame. The dump's test seams are package-private, so the clock's
 * behavioural pin lives in this package beside FfpMatrixDumpTest.
 */
final class ShaderManagerEndFrameClockTest {

    @AfterEach
    void disarm() {
        FfpMatrixDump.setEnabledForTest(false);
        FfpMatrixDump.resetForTest();
    }

    @Test
    void endFrameAdvancesTheDumpClock() {
        FfpMatrixDump.resetForTest();
        FfpMatrixDump.setEnabledForTest(true);
        assertEquals(0, FfpMatrixDump.frameForTest());
        ShaderManager.endFrame();
        assertEquals(1, FfpMatrixDump.frameForTest());
        ShaderManager.endFrame();
        assertEquals(2, FfpMatrixDump.frameForTest());
    }
}
