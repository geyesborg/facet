package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.vulkan.GlsmImmediateState;

/**
 * The compiling-list register contract of the direct-GL display-list manager (G2-07,
 * NEON ruling 2026-11-28): the manager is the open/close owner for the direct-GL
 * path and publishes the compiling id to the shared register - the open before
 * {@code glNewList} returns, the restore (the outer id when nested, 0 at the
 * outermost level) after {@code glEndList} - and a converter excursion must not
 * overwrite the id in between.
 */
final class DisplayListRegisterContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
        GlsmImmediateState.current().discardCompileSave();
        GlsmImmediateState.current().color(1.0f, 1.0f, 1.0f, 1.0f);
    }

    @Test
    void openPublishesAndCloseRestoresZero() {
        assertEquals(0, this.register.compilingListId());
        DisplayListManager.glNewList(7, GL_COMPILE);
        assertEquals(7, this.register.compilingListId());
        DisplayListManager.glEndList();
        assertEquals(0, this.register.compilingListId());
    }

    @Test
    void nestedListsRestoreTheOuterId() {
        DisplayListManager.glNewList(11, GL_COMPILE);
        assertEquals(11, this.register.compilingListId());
        DisplayListManager.glNewList(12, GL_COMPILE);
        assertEquals(12, this.register.compilingListId());
        DisplayListManager.glEndList();
        assertEquals(11, this.register.compilingListId());
        DisplayListManager.glEndList();
        assertEquals(0, this.register.compilingListId());
    }

    @Test
    void compileListLeavesTheCallersColourCurrent() {
        // Harvest C-03 (0.3 c08d23f5e): a GL_COMPILE list records its colour commands
        // instead of executing them, so the colour current after glEndList is the
        // caller's, not the list's last recorded one.
        GlsmImmediateState state = GlsmImmediateState.current();
        state.color(0.0f, 0.0f, 1.0f, 1.0f);
        DisplayListManager.glNewList(21, GL_COMPILE);
        state.color(1.0f, 0.0f, 0.0f, 1.0f);
        DisplayListManager.glEndList();
        assertEquals(0.0f, state.red());
        assertEquals(1.0f, state.blue());
    }

    @Test
    void compileAndExecuteKeepsItsColourAndConsumesTheSave() {
        // GL_COMPILE_AND_EXECUTE is the spec's exception: its colour legitimately
        // stays current. The snapshot must still be consumed, or the next compile's
        // save would be dropped as a stale second arrival.
        GlsmImmediateState state = GlsmImmediateState.current();
        state.color(0.0f, 0.0f, 1.0f, 1.0f);
        DisplayListManager.glNewList(22, GL_COMPILE_AND_EXECUTE);
        state.color(1.0f, 0.0f, 0.0f, 1.0f);
        DisplayListManager.glEndList();
        assertEquals(1.0f, state.red());
        state.color(0.0f, 1.0f, 0.0f, 1.0f);
        DisplayListManager.glNewList(23, GL_COMPILE);
        state.color(1.0f, 1.0f, 0.0f, 1.0f);
        DisplayListManager.glEndList();
        assertEquals(1.0f, state.green(), "the second compile restores its own caller's colour");
        assertEquals(0.0f, state.blue());
    }

    @Test
    void converterExcursionLeavesTheCompilingIdUntouched() {
        DisplayListManager.glNewList(9, GL_COMPILE);
        DirectGlDispatcher.enterLane3();
        DirectGlDispatcher.exitLane3();
        assertEquals(9, this.register.compilingListId());
        DisplayListManager.glEndList();
        assertEquals(0, this.register.compilingListId());
    }
}
