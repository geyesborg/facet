package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLTypes;
import org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities;
import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;
import org.soutalab.facet.glcompat.recording.commands.AttribLayoutKey;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The legacy immediate-capture contracts (0.3 harvest S5-T02), in the current capture's vocabulary.
 * <p>
 * The 0.3 capture packed a run as position, then texture, then colour; saturated the colour before
 * byte conversion; and refused what it could not draw by name. The current capture is the
 * {@link DirectTessellator} behind {@link ImmediateModeRecorder} plus the {@link AccumulatedDraw}
 * snapshot a compiled list owns, and each rule has its seat here: the packed order in the
 * tessellator's format, the saturation in {@code setColorRGBA}, the named refusals at the recorder's
 * front door, and - at the {@link CompiledDisplayList} level - the copy contract the 0.3
 * {@code CompiledLegacyRun} carried: a compiled list owns its bytes, so later recording cannot
 * rewrite it. (The 0.3 W=0 rule has no counterpart: the current capture's vertices are xyz-only.)
 * The layout-key half pins the VAO side's strictness in its current form: a packed layout is exactly
 * the declared attributes in order - a swapped interleave or an unnormalised colour is a different
 * key, never silently the same layout.
 */
class LegacyImmediateCaptureContractTest {

    private static final int GL_COMPILE = 0x1300;

    // Ids no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_A = 780301;
    private static final int LIST_B = 780302;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_A, 1);
        DisplayListManager.glDeleteLists(LIST_B, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    /** Emits one textured, coloured quad into a fresh tessellator and snapshots it. */
    private static AccumulatedDraw snapshotQuad(int red, int green, int blue, int alpha) {
        DirectTessellator tessellator = new DirectTessellator(8192);
        try {
            tessellator.startDrawing(GL11.GL_QUADS);
            tessellator.setColorRGBA(red, green, blue, alpha);
            tessellator.addVertexWithUV(1f, 2f, 3f, 0.25, 0.5);
            tessellator.addVertexWithUV(2f, 2f, 3f, 0.25, 0.5);
            tessellator.addVertexWithUV(2f, 3f, 3f, 0.25, 0.5);
            tessellator.addVertexWithUV(1f, 3f, 3f, 0.25, 0.5);
            tessellator.draw();
            return new AccumulatedDraw(tessellator, 0, 0, false);
        } finally {
            tessellator.delete();
        }
    }

    @Test
    void aTexturedQuadPacksPositionThenTextureThenColour() {
        AccumulatedDraw draw = snapshotQuad(0x11, 0x22, 0x33, 0xFF);
        try {
            ByteBuffer packed = draw.drawBuffers.get(0);
            assertEquals(24, draw.format.getVertexSize(),
                    "the packed vertex is position (12) + texture (8) + colour (4)");
            assertEquals(1f, packed.getFloat(0), "position x first");
            assertEquals(2f, packed.getFloat(4), "position y");
            assertEquals(3f, packed.getFloat(8), "position z");
            assertEquals(0.25f, packed.getFloat(12), "the texture coordinate follows the position");
            assertEquals(0.5f, packed.getFloat(16));
            assertEquals(0xFF332211, packed.getInt(20),
                    "the colour is the last field, packed alpha|blue|green|red");
        } finally {
            for (ByteBuffer buffer : draw.drawBuffers) {
                MemoryUtilities.memFree(buffer);
            }
        }
    }

    @Test
    void colourIsSaturatedBeforeItIsPacked() {
        AccumulatedDraw draw = snapshotQuad(300, -5, 128, 255);
        try {
            int packed = draw.drawBuffers.get(0).getInt(20);
            assertEquals(255, packed & 0xFF, "red above the range saturates to 255, not a wrapped byte");
            assertEquals(0, (packed >> 8) & 0xFF, "green below the range saturates to 0");
            assertEquals(128, (packed >> 16) & 0xFF);
            assertEquals(255, (packed >> 24) & 0xFF);
        } finally {
            for (ByteBuffer buffer : draw.drawBuffers) {
                MemoryUtilities.memFree(buffer);
            }
        }
    }

    @Test
    void theRecorderRefusesVerticesOutsideABeginEndByName() {
        // Normalise the shared tessellator first: an empty begin/end pair leaves it not drawing.
        ImmediateModeRecorder.begin(GL11.GL_QUADS);
        ImmediateModeRecorder.end();
        IllegalStateException vertex = assertThrows(IllegalStateException.class,
                () -> ImmediateModeRecorder.vertex(0f, 0f, 0f),
                "a vertex with no begin is refused, not silently drawn");
        assertTrue(vertex.getMessage().contains("glVertex"), vertex.getMessage());
        IllegalStateException end = assertThrows(IllegalStateException.class, ImmediateModeRecorder::end);
        assertTrue(end.getMessage().contains("glEnd"), end.getMessage());
    }

    @Test
    void aCompiledListOwnsItsBytesAgainstLaterRecording() {
        DisplayListManager.glNewList(LIST_A, GL_COMPILE);
        DisplayListManager.recordColor(1.0f, 0.0f, 0.0f, 1.0f);
        DisplayListManager.recordEnable(GL11.GL_BLEND);
        DisplayListManager.glEndList();
        CompiledDisplayList first = DisplayListManager.getDisplayList(LIST_A);
        it.unimi.dsi.fastutil.ints.Int2IntMap countsBefore =
                new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap(first.getCommandCounts());
        java.util.List<Integer> opcodesBefore = new java.util.ArrayList<>();
        for (int opcode : first.getCommandOpcodes()) {
            opcodesBefore.add(opcode);
        }

        DisplayListManager.glNewList(LIST_B, GL_COMPILE);
        DisplayListManager.recordColor(0.0f, 1.0f, 0.0f, 1.0f);
        DisplayListManager.recordColor(0.0f, 0.0f, 1.0f, 1.0f);
        DisplayListManager.recordDisable(GL11.GL_BLEND);
        DisplayListManager.glEndList();

        assertEquals(countsBefore, first.getCommandCounts(),
                "recording another list must not rewrite the first list's commands");
        java.util.List<Integer> opcodesAfter = new java.util.ArrayList<>();
        for (int opcode : first.getCommandOpcodes()) {
            opcodesAfter.add(opcode);
        }
        assertEquals(opcodesBefore, opcodesAfter);
    }

    @Test
    void aPackedLayoutIsExactlyTheDeclaredAttributesInOrder() {
        int[] locations = {0, 1, 2};
        int[] sizes = {3, 2, 4};
        int[] types = {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE};
        AttribLayoutKey packed = new AttribLayoutKey(locations, sizes, types,
                new boolean[] {false, false, true});
        assertEquals(0, packed.offset(0), "position first");
        assertEquals(12, packed.offset(1), "texture after the position");
        assertEquals(20, packed.offset(2), "colour after the texture");
        assertEquals(24, packed.stride());

        AttribLayoutKey swapped = new AttribLayoutKey(new int[] {0, 2, 1}, new int[] {3, 4, 2},
                new int[] {GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE, GL11.GL_FLOAT},
                new boolean[] {false, true, false});
        assertNotEquals(packed, swapped,
                "colour before texture is an interleave the layout does not know: a different key");
        assertEquals(12, swapped.offset(1), "in the swapped layout the colour sits where the texture was");
        assertEquals(16, swapped.offset(2));

        AttribLayoutKey unnormalised = new AttribLayoutKey(locations, sizes, types,
                new boolean[] {false, false, false});
        assertNotEquals(packed, unnormalised,
                "an unnormalised byte field is an integer attribute, not the colour: a different key");
    }
}
