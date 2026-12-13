package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.vulkan.NativeTextureBindings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The excursion seed's texture unit (q-0957: a recorded display list - Flan's
 * Colt - replayed as a white silhouette). {@code syncFromRegister} files the
 * register's bound texture name into the converter store under one texture
 * unit, and the excursion's draws resolve their sampler under the game's
 * active unit. The register key's unit is written only by the
 * GlStateManager-route mirror, so a game that switches units through the raw
 * route ({@code OpenGlHelper.setActiveTexture}, the light-map bracket every
 * frame) leaves the key's unit stale: the seed filed the bound name on the
 * stale unit, the draw read the game's unit, and the sampler landed on
 * whatever the store's stale slot held.
 * <p>
 * These tests execute {@link DirectGlStateTracker#syncFromRegister(LightStateRegister)}
 * directly against {@link NativeTextureBindings} and {@link DirectGlRuntime}
 * (no source-string checks;).
 */
class DirectGlTextureSeedUnitContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;

    private int savedActiveUnit;
    private int[] savedTexture2d;

    @BeforeEach
    void snapshotAndClearLedger() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        this.savedActiveUnit = bindings.activeUnit();
        this.savedTexture2d = new int[NativeTextureBindings.UNIT_COUNT];
        for (int unit = 0; unit < NativeTextureBindings.UNIT_COUNT; unit++) {
            this.savedTexture2d[unit] = bindings.texture2d(unit);
            bindings.activeUnit(unit);
            bindings.bindTexture2d(0);
        }
        bindings.activeUnit(0);
    }

    @AfterEach
    void restoreLedger() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        for (int unit = 0; unit < NativeTextureBindings.UNIT_COUNT; unit++) {
            bindings.activeUnit(unit);
            bindings.bindTexture2d(this.savedTexture2d[unit]);
        }
        bindings.activeUnit(this.savedActiveUnit);
    }

    @Test
    void seedUnitComesFromTheDualRouteLedger() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        // Raw-route unit switch (e.g. OpenGlHelper.setActiveTexture) moves the
        // dual-route ledger to unit 3 while the manager-route key stays at unit 0.
        bindings.activeUnit(3);

        DirectGlRuntime runtime = new DirectGlRuntime();
        try (LightStateRegister register = new LightStateRegister()) {
            register.setKey(RenderStateKey.builder().activeTextureUnit(0).build());
            runtime.stateTracker.syncFromRegister(register);
        }

        assertEquals(3, runtime.resourceStore.activeTextureUnit,
                "the seed's active unit must come from NativeTextureBindings, not the stale register key");
    }

    @Test
    void seedNoLongerFilesUnderTheKeyUnit() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        bindings.activeUnit(2);

        DirectGlRuntime runtime = new DirectGlRuntime();
        try (LightStateRegister register = new LightStateRegister()) {
            register.setKey(RenderStateKey.builder().activeTextureUnit(5).build());
            register.setBoundTextureId(116);
            runtime.stateTracker.syncFromRegister(register);
        }

        assertEquals(2, runtime.resourceStore.activeTextureUnit);
        assertEquals(116, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(2, GL_TEXTURE_2D)),
                "the bound texture must be filed under the dual-route ledger's unit");
        assertNull(runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(5, GL_TEXTURE_2D)),
                "the stale register key's unit must not receive the bound texture");

        // Out-of-key-range unit (> 15) falls back to the register key's unit.
        bindings.activeUnit(16);
        try (LightStateRegister register = new LightStateRegister()) {
            register.setKey(RenderStateKey.builder().activeTextureUnit(4).build());
            register.setBoundTextureId(222);
            runtime.stateTracker.syncFromRegister(register);
        }

        assertEquals(4, runtime.resourceStore.activeTextureUnit,
                "an out-of-range ledger unit (> 15) falls back to the register key's unit");
        assertEquals(222, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(4, GL_TEXTURE_2D)),
                "when falling back from an out-of-range unit, the bound texture is filed under the fallback unit");
    }

    @Test
    void seedFilesEveryUnitFromTheLedger() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        bindings.activeUnit(0);
        bindings.bindTexture2d(116);
        bindings.activeUnit(1);
        bindings.bindTexture2d(201);
        bindings.activeUnit(7);
        bindings.bindTexture2d(707);
        bindings.activeUnit(15);
        bindings.bindTexture2d(1515);
        bindings.activeUnit(16);
        bindings.bindTexture2d(1616);
        // Enter the excursion with a non-zero active unit (e.g. lightmap bracket left unit 1 active).
        bindings.activeUnit(1);

        DirectGlRuntime runtime = new DirectGlRuntime();
        try (LightStateRegister register = new LightStateRegister()) {
            register.setKey(RenderStateKey.builder().activeTextureUnit(0).build());
            register.setBoundTextureId(201);
            runtime.stateTracker.syncFromRegister(register);
        }

        assertEquals(116, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(0, GL_TEXTURE_2D)),
                "unit 0 must be seeded from the ledger even when entering with a non-zero active unit (q-0990)");
        assertEquals(201, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(1, GL_TEXTURE_2D)));
        assertEquals(707, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(7, GL_TEXTURE_2D)));
        assertEquals(1515, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(15, GL_TEXTURE_2D)));
        assertNull(runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(16, GL_TEXTURE_2D)),
                "units outside the register key's 0..15 range are not seeded");
    }

    @Test
    void seedRemovesSlotsWhoseLedgerNameIsZero() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        bindings.activeUnit(3);
        bindings.bindTexture2d(303);

        DirectGlRuntime runtime = new DirectGlRuntime();
        // Pre-populate stale leftovers from a previous excursion on units 0, 3, and 15.
        runtime.resourceStore.boundTextures.put(DirectGlStateTracker.textureKey(0, GL_TEXTURE_2D), Integer.valueOf(900));
        runtime.resourceStore.boundTextures.put(DirectGlStateTracker.textureKey(3, GL_TEXTURE_2D), Integer.valueOf(903));
        runtime.resourceStore.boundTextures.put(DirectGlStateTracker.textureKey(15, GL_TEXTURE_2D), Integer.valueOf(915));

        try (LightStateRegister register = new LightStateRegister()) {
            register.setKey(RenderStateKey.builder().activeTextureUnit(3).build());
            register.setBoundTextureId(303);
            runtime.stateTracker.syncFromRegister(register);
        }

        assertFalse(runtime.resourceStore.boundTextures.containsKey(
                DirectGlStateTracker.textureKey(0, GL_TEXTURE_2D)),
                "a unit whose ledger name is 0 must have its stale store slot removed");
        assertFalse(runtime.resourceStore.boundTextures.containsKey(
                DirectGlStateTracker.textureKey(15, GL_TEXTURE_2D)),
                "every unit 0..15 whose ledger name is 0 must have its stale slot removed");
        assertEquals(303, runtime.resourceStore.boundTextures.get(
                DirectGlStateTracker.textureKey(3, GL_TEXTURE_2D)),
                "non-zero ledger unit is updated to its live binding");
    }

    @Test
    void boundNameIsFiledUnderTheSeededUnit() {
        NativeTextureBindings bindings = NativeTextureBindings.current();
        bindings.activeUnit(4);
        bindings.bindTexture2d(400);

        DirectGlRuntime runtime = new DirectGlRuntime();
        try (LightStateRegister register = new LightStateRegister()) {
            register.setKey(RenderStateKey.builder().activeTextureUnit(1).build());
            register.setBoundTextureId(444);
            runtime.stateTracker.syncFromRegister(register);

            assertEquals(4, runtime.resourceStore.activeTextureUnit);
            assertEquals(444, runtime.resourceStore.boundTextures.get(
                    DirectGlStateTracker.textureKey(4, GL_TEXTURE_2D)),
                    "the register's bound name is filed under the seeded (dual-route) unit, overriding the ledger");
            assertNull(runtime.resourceStore.boundTextures.get(
                    DirectGlStateTracker.textureKey(1, GL_TEXTURE_2D)),
                    "the stale register key unit is untouched");

            // Exact C-3 removal on the seeded unit when register reports 0 ("nothing bound").
            register.setBoundTextureId(0);
            runtime.stateTracker.syncFromRegister(register);

            assertFalse(runtime.resourceStore.boundTextures.containsKey(
                    DirectGlStateTracker.textureKey(4, GL_TEXTURE_2D)),
                    "when register reports boundTextureId == 0, the seeded unit's slot is removed");
        }
    }
}
