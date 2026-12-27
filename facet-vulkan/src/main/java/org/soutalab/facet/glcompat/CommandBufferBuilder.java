package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.recording.AccumulatedDraw;
import org.soutalab.facet.glcompat.recording.CommandBuffer;
import org.soutalab.facet.glcompat.recording.CommandBufferProcessor;

import java.util.List;

/**
 * Builds final command buffers from raw command buffers and compiled VBO data.
 * Bridges the gap between VBO compilation (glsm types) and buffer processing (recording types).
 */
public final class CommandBufferBuilder {

    private CommandBufferBuilder() {}

    /**
     * Copies every raw command to the final buffer, emitting each accumulated draw range
     * immediately before the raw command at its recorded command index. Draws recorded past
     * the last raw command are emitted at the end, in list order.
     */
    public static void buildFromRawBuffer(
            CommandBuffer rawBuffer,
            List<AccumulatedDraw> accumulatedDraws,
            CommandBuffer finalBuffer) {

        rawBuffer.resetRead();
        int rangeIndex = 0;
        // VBO indices count compiled draws, not accumulated draws: one that
        // spans a draw-mode change compiles to one VBO draw per same-mode
        // run, in list order, so the index base advances by each draw's run
        // count rather than by one per accumulated draw.
        int vboIndex = 0;
        for (int cmdIndex = 0; rawBuffer.hasRemaining(); cmdIndex++) {
            // The draw's command index names the raw-command slot it precedes: a draw recorded
            // before the next raw command must replay before that command, while a draw whose
            // matrix barrier wrote a raw command at its prior slot was indexed after it.
            while (rangeIndex < accumulatedDraws.size()
                    && accumulatedDraws.get(rangeIndex).commandIndex == cmdIndex) {
                vboIndex += appendDrawRange(accumulatedDraws.get(rangeIndex), finalBuffer, vboIndex);
                rangeIndex++;
            }
            CommandBufferProcessor.copyCommand(rawBuffer, finalBuffer);
        }
        while (rangeIndex < accumulatedDraws.size()) {
            vboIndex += appendDrawRange(accumulatedDraws.get(rangeIndex), finalBuffer, vboIndex);
            rangeIndex++;
        }
    }

    /**
     * Appends one draw range per same-mode run of {@code draw}, starting at
     * {@code vboIdx}; the restore variant rides the last range, where the
     * last-vertex state it restores was captured. Returns the run count.
     */
    private static int appendDrawRange(AccumulatedDraw draw, CommandBuffer out, int vboIdx) {
        final AccumulatedDraw.RestoreData restore = draw.restoreData;
        int runs = draw.modeRunCount();
        for (int run = 0; run < runs; run++) {
            if (restore == null || run < runs - 1) {
                out.writeDrawRange(vboIdx + run);
            } else {
                out.writeDrawRangeRestore(vboIdx + run, restore);
            }
        }
        return runs;
    }
}
