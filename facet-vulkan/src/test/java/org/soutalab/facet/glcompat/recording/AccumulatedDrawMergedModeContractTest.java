package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities;
import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A merged accumulated draw can span a draw-mode change: a display list that
 * draws quads, then triangles, in one vertex format with no state command
 * between merges into one {@link AccumulatedDraw} (the merge seat checks
 * format and state generation, not mode). The draw used to carry only the
 * first buffer's mode, and {@link DisplayListVBOBuilder} replayed every
 * merged buffer under it, so the triangles were quad-converted (and quads
 * merged after triangles drawn as raw triangles). Each buffer now carries
 * its own mode, the builder compiles one draw per maximal same-mode run,
 * and {@link AccumulatedDraw#modeRunCount()} is the one count the command
 * builder's draw ranges advance by. A same-mode merge stays one compiled
 * draw, and merging a different vertex layout is refused by name.
 */
class AccumulatedDrawMergedModeContractTest {

    @Test
    void aModeChangeInsideAMergedDrawCompilesOneDrawPerRun() throws Exception {
        DirectTessellator tessellator = new DirectTessellator(8192);
        try {
            drawQuad(tessellator, 1f);
            AccumulatedDraw accumulated = new AccumulatedDraw(tessellator, 0, 0, false);
            try {
                tessellator.reset();
                drawTriangle(tessellator, 10f);
                accumulated.mergeDraw(tessellator, false);

                tessellator.reset();
                drawQuad(tessellator, 20f);
                accumulated.mergeDraw(tessellator, false);

                assertEquals(List.of(GL11.GL_QUADS, GL11.GL_TRIANGLES, GL11.GL_QUADS),
                        accumulated.drawModes, "each merged buffer keeps its own mode");
                assertEquals(GL11.GL_QUADS, accumulated.drawMode,
                        "the first buffer's mode stays the draw's headline mode");
                assertEquals(3, accumulated.modeRunCount(),
                        "quads, triangles, quads is three same-mode runs");

                DisplayListVBOBuilder builder = new DisplayListVBOBuilder()
                        .addDraws(List.of(accumulated));
                assertEquals(3, compiledCount(builder),
                        "the builder compiles one VBO draw per run, not one per accumulated draw");
                List<?> runs = compiledRuns(builder, accumulated.format.getVertexFlags());
                assertEquals(3, runs.size());
                assertEquals(GL11.GL_QUADS, runMode(runs.get(0)));
                assertEquals(GL11.GL_TRIANGLES, runMode(runs.get(1)),
                        "the triangle buffer replays as triangles, not quad-converted");
                assertEquals(GL11.GL_QUADS, runMode(runs.get(2)));
                assertEquals(0, runIndex(runs.get(0)));
                assertEquals(1, runIndex(runs.get(1)));
                assertEquals(2, runIndex(runs.get(2)),
                        "compiled indices follow run order, matching the draw ranges");
            } finally {
                free(accumulated);
            }
        } finally {
            tessellator.delete();
        }
    }

    @Test
    void aSameModeMergeStaysOneCompiledDraw() throws Exception {
        DirectTessellator tessellator = new DirectTessellator(8192);
        try {
            drawQuad(tessellator, 1f);
            AccumulatedDraw accumulated = new AccumulatedDraw(tessellator, 0, 0, false);
            try {
                tessellator.reset();
                drawQuad(tessellator, 10f);
                accumulated.mergeDraw(tessellator, false);

                assertEquals(List.of(GL11.GL_QUADS, GL11.GL_QUADS), accumulated.drawModes);
                assertEquals(1, accumulated.modeRunCount());

                DisplayListVBOBuilder builder = new DisplayListVBOBuilder()
                        .addDraws(List.of(accumulated));
                assertEquals(1, compiledCount(builder),
                        "a same-mode merge compiles to the single draw it always was");
                List<?> runs = compiledRuns(builder, accumulated.format.getVertexFlags());
                assertEquals(1, runs.size());
                assertEquals(2, runBuffers(runs.get(0)).size(),
                        "both buffers ride the one compiled draw");
            } finally {
                free(accumulated);
            }
        } finally {
            tessellator.delete();
        }
    }

    @Test
    void mergingADifferentVertexLayoutIsRefusedNamingBoth() {
        DirectTessellator tessellator = new DirectTessellator(8192);
        try {
            drawQuad(tessellator, 1f);
            AccumulatedDraw accumulated = new AccumulatedDraw(tessellator, 0, 0, false);
            try {
                tessellator.reset();
                // Position only: a different vertex layout from the
                // texture-and-colour quad above.
                tessellator.startDrawing(GL11.GL_QUADS);
                tessellator.addVertex(0f, 0f, 0f);
                tessellator.addVertex(1f, 0f, 0f);
                tessellator.addVertex(1f, 1f, 0f);
                tessellator.addVertex(0f, 1f, 0f);
                tessellator.draw();

                IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                        () -> accumulated.mergeDraw(tessellator, false));
                assertTrue(error.getMessage().contains("format flags"), error.getMessage());
                assertEquals(1, accumulated.drawBuffers.size(),
                        "the refused merge allocates and appends nothing");
                assertEquals(1, accumulated.drawModes.size());
            } finally {
                free(accumulated);
            }
        } finally {
            tessellator.delete();
        }
    }

    private static int compiledCount(DisplayListVBOBuilder builder) throws Exception {
        Field count = DisplayListVBOBuilder.class.getDeclaredField("count");
        count.setAccessible(true);
        return count.getInt(builder);
    }

    private static List<?> compiledRuns(DisplayListVBOBuilder builder, int formatFlags)
            throws Exception {
        Field formats = DisplayListVBOBuilder.class.getDeclaredField("formats");
        formats.setAccessible(true);
        return ((List<?>[]) formats.get(builder))[formatFlags];
    }

    private static int runMode(Object run) throws Exception {
        Field mode = run.getClass().getDeclaredField("drawMode");
        mode.setAccessible(true);
        return mode.getInt(run);
    }

    private static int runIndex(Object run) throws Exception {
        Field index = run.getClass().getDeclaredField("drawIndex");
        index.setAccessible(true);
        return index.getInt(run);
    }

    private static List<?> runBuffers(Object run) throws Exception {
        Field buffers = run.getClass().getDeclaredField("buffers");
        buffers.setAccessible(true);
        return (List<?>) buffers.get(run);
    }

    private static void free(AccumulatedDraw accumulated) {
        for (ByteBuffer buffer : accumulated.drawBuffers) {
            MemoryUtilities.memFree(buffer);
        }
    }

    /** Emits one quad with texture and colour, so the packed format carries both. */
    private static void drawQuad(DirectTessellator tessellator, float x) {
        tessellator.startDrawing(GL11.GL_QUADS);
        tessellator.setColorRGBA(255, 0, 0, 255);
        tessellator.addVertexWithUV(x, 0f, 0f, 0.0, 0.0);
        tessellator.addVertexWithUV(x + 1f, 0f, 0f, 1.0, 0.0);
        tessellator.addVertexWithUV(x + 1f, 1f, 0f, 1.0, 1.0);
        tessellator.addVertexWithUV(x, 1f, 0f, 0.0, 1.0);
        tessellator.draw();
    }

    /** Emits one triangle in the same texture-and-colour format as {@link #drawQuad}. */
    private static void drawTriangle(DirectTessellator tessellator, float x) {
        tessellator.startDrawing(GL11.GL_TRIANGLES);
        tessellator.setColorRGBA(0, 255, 0, 255);
        tessellator.addVertexWithUV(x, 0f, 0f, 0.0, 0.0);
        tessellator.addVertexWithUV(x + 1f, 0f, 0f, 1.0, 0.0);
        tessellator.addVertexWithUV(x, 1f, 0f, 0.0, 1.0);
        tessellator.draw();
    }
}
