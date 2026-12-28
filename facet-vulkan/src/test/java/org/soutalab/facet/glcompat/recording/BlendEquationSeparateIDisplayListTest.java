package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBlend;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;

/**
 * Display-list behavior for {@code glBlendEquationSeparatei} (q-facet-v040-2442).
 * The unindexed blend equations already recorded through BLEND_EQUATION, but
 * the indexed form fell through to the executor while a list was compiling:
 * it executed at compile time (for buffer 0 it also overwrote the cached
 * equations) and was missing at playback. The contract: inside GL_COMPILE
 * the call is recorded and live state is left untouched; at glCallList the
 * recorded equations land.
 */
class BlendEquationSeparateIDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_FUNC_ADD = 0x8006;
    private static final int GL_FUNC_SUBTRACT = 0x800A;
    private static final int GL_FUNC_REVERSE_SUBTRACT = 0x800B;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780212;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void serializedFormRoundTrips() {
        CommandRecorder recorder = new CommandRecorder();
        recorder.recordBlendEquationSeparatei(2, GL_FUNC_SUBTRACT, GL_FUNC_REVERSE_SUBTRACT);
        assertEquals(1, recorder.getCommandCount());

        CommandBuffer out = new CommandBuffer();
        CommandBuffer raw = recorder.getBuffer();
        raw.resetRead();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }
        assertEquals(16, out.size());
        assertEquals(GLCommand.BLEND_EQUATION_SEPARATE_I, memGetInt(out.address()));
        assertEquals(16, GLCommand.getCommandSize(GLCommand.BLEND_EQUATION_SEPARATE_I, out.address()));
        out.resetRead();
        assertEquals(GLCommand.BLEND_EQUATION_SEPARATE_I, out.readInt());
        assertEquals(2, out.readInt());
        assertEquals(GL_FUNC_SUBTRACT, out.readInt());
        assertEquals(GL_FUNC_REVERSE_SUBTRACT, out.readInt());
        assertFalse(out.hasRemaining());

        recorder.free();
        out.free();
    }

    @Test
    void indexedBlendEquationIsCompiledNotExecutedAndAppliesOnCall() {
        GLContextState ctx = GLStateManager.ctx();
        int rgbBefore = ctx.blendState.getEquationRgb();
        int alphaBefore = ctx.blendState.getEquationAlpha();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMBlend.glBlendEquationSeparatei(0, GL_FUNC_SUBTRACT, GL_FUNC_REVERSE_SUBTRACT);
            GLSMBlend.glBlendEquationSeparatei(2, GL_FUNC_ADD, GL_FUNC_ADD);
        }, "recording an indexed blend equation into a display list must not throw");
        DisplayListManager.glEndList();

        assertEquals(rgbBefore, ctx.blendState.getEquationRgb(),
                "compile must not execute glBlendEquationSeparatei(0, ...)");
        assertEquals(alphaBefore, ctx.blendState.getEquationAlpha(),
                "compile must not execute glBlendEquationSeparatei(0, ...)");

        DisplayListManager.glCallList(LIST_ID);

        assertEquals(GL_FUNC_SUBTRACT, ctx.blendState.getEquationRgb());
        assertEquals(GL_FUNC_REVERSE_SUBTRACT, ctx.blendState.getEquationAlpha());
        GLSMBlend.glBlendEquation(GL_FUNC_ADD);
        NativeRasterState.current().blendEquation(GL_FUNC_ADD, GL_FUNC_ADD);
        RenderStateTable.current().setBlendEquation(GL_FUNC_ADD, GL_FUNC_ADD);
    }
}
