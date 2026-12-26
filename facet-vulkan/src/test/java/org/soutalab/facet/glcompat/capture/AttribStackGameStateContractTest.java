package org.soutalab.facet.glcompat.capture;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code glPushAttrib} has to save what the game last set. {@code GlStateManager} writes only
 * {@link RenderStateTable}; the native ledgers hear of it at the next converter excursion. A push that
 * saved the ledgers' older values handed them back at the pop: a mod's outline pass
 * ({@code glPushAttrib(GL_ENABLE_BIT)}, {@code glDisable(GL_TEXTURE_2D)}, {@code glPopAttrib()}) left
 * texturing off, and the held block drawn next came out plain white.
 */
final class AttribStackGameStateContractTest {
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_ENABLE_BIT = 0x2000;
    private static final int GL_COLOR_BUFFER_BIT = 0x4000;
    private static final int GL_TEXTURE_BIT = 0x40000;
    private static final int GL_FUNC_ADD = 0x8006;
    private static final int GL_FUNC_SUBTRACT = 0x800A;

    private final RenderStateTable game = RenderStateTable.current();
    private Field installedField;
    private Object previousInstalled;

    @BeforeEach
    void installEntry() throws Exception {
        Constructor<DirectGlCaptureEntry> constructor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        this.installedField = DirectGlCaptureEntry.class.getDeclaredField("installed");
        this.installedField.setAccessible(true);
        this.previousInstalled = this.installedField.get(null);
        this.installedField.set(null, constructor.newInstance());
        defaults();
    }

    @AfterEach
    void restore() throws Exception {
        defaults();
        this.installedField.set(null, this.previousInstalled);
    }

    private void defaults() {
        this.game.setActiveTextureUnit(1);
        this.game.setTexture2dEnabled(true);
        this.game.bindTexture(1, 0);
        this.game.setActiveTextureUnit(0);
        this.game.setTexture2dEnabled(true);
        this.game.bindTexture(0, 0);
        this.game.setBlendEnabled(false);
        this.game.setBlendFuncSeparate(1, 0, 1, 0);
        this.game.setBlendEquation(GL_FUNC_ADD, GL_FUNC_ADD);
        this.game.setColorMask(true, true, true, true);
        this.game.syncToHousehold();
    }

    /** Effortless Building's outline bracket, as its RenderHandler issues it. */
    private static void outlinePass() {
        DirectGlCaptureEntry.pushAttrib(GL_ENABLE_BIT);
        DirectGlCaptureEntry.setCapability(GL_TEXTURE_2D, false);
        DirectGlCaptureEntry.setCapability(GL_BLEND, true);
        DirectGlCaptureEntry.popAttrib();
    }

    @Test
    void texturingSwitchedBackOnByTheGameSurvivesAModsOutlinePass() {
        // An excursion while the game had texturing off leaves the ledger at "off".
        this.game.setTexture2dEnabled(false);
        this.game.syncToHousehold();
        this.game.setTexture2dEnabled(true);

        outlinePass();
        assertTrue(this.game.texture2dEnabled(), "the held item drawn next must still be textured");
        outlinePass();
        assertTrue(this.game.texture2dEnabled(), "nor may a second frame's pass lose it");
    }

    @Test
    void texturingSwitchedOffByTheGameIsStillOffAfterThePop() {
        this.game.setTexture2dEnabled(false);
        outlinePass();
        assertFalse(this.game.texture2dEnabled());
    }

    @Test
    void theFlagIsSavedForTheUnitTheGameSelected() {
        this.game.setActiveTextureUnit(1);
        this.game.setTexture2dEnabled(false);

        DirectGlCaptureEntry.pushAttrib(GL_ENABLE_BIT);
        DirectGlCaptureEntry.setCapability(GL_TEXTURE_2D, true);
        DirectGlCaptureEntry.popAttrib();

        assertFalse(this.game.texture2dEnabled(1), "the light map unit keeps its own flag");
        assertTrue(this.game.texture2dEnabled(0), "the base unit is not touched");
    }

    @Test
    void blendingSetByTheGameSurvivesPushAndPop() {
        this.game.setBlendEnabled(true);
        this.game.setBlendFuncSeparate(770, 771, 1, 0);
        this.game.setBlendEquation(GL_FUNC_SUBTRACT, GL_FUNC_ADD);

        DirectGlCaptureEntry.pushAttrib(GL_ENABLE_BIT | GL_COLOR_BUFFER_BIT);
        DirectGlCaptureEntry.setCapability(GL_BLEND, false);
        this.game.setBlendFuncSeparate(1, 1, 1, 1);
        this.game.setBlendEquation(GL_FUNC_ADD, GL_FUNC_ADD);
        DirectGlCaptureEntry.popAttrib();

        assertTrue(this.game.blendEnabled());
        assertEquals(770, this.game.blendSrcRgb());
        assertEquals(771, this.game.blendDstRgb());
        assertEquals(1, this.game.blendSrcAlpha());
        assertEquals(0, this.game.blendDstAlpha());
        assertEquals(GL_FUNC_SUBTRACT, this.game.blendEquationRgb());
        assertEquals(GL_FUNC_ADD, this.game.blendEquationAlpha());
    }

    @Test
    void theBoundTextureAndUnitComeBackForTheGame() {
        this.game.bindTexture(0, 7);
        this.game.setActiveTextureUnit(1);
        this.game.bindTexture(1, 9);
        this.game.setActiveTextureUnit(0);

        DirectGlCaptureEntry.pushAttrib(GL_TEXTURE_BIT);
        this.game.bindTexture(0, 21);
        this.game.setActiveTextureUnit(1);
        DirectGlCaptureEntry.popAttrib();

        assertEquals(0, this.game.activeTextureUnit());
        assertEquals(7, this.game.boundTextureId(0));
        assertEquals(9, this.game.boundTextureId(1));
    }
}
