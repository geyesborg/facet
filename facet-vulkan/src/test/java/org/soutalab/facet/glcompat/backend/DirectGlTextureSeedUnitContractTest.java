package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * whatever the store's stale slot held. These pins hold the seed to the
 * dual-route ledger ({@code NativeTextureBindings}), which both routes write,
 * so the filing unit is the game's unit.
 */
class DirectGlTextureSeedUnitContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static String syncFromRegister() throws IOException {
        String tracker = source(
                "org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java");
        int seat = tracker.indexOf("public void syncFromRegister(");
        assertTrue(seat >= 0, "syncFromRegister seat not found");
        int end = tracker.indexOf("\n    /**", seat);
        assertTrue(end > seat, "syncFromRegister end not found");
        return tracker.substring(seat, end);
    }

    @Test
    void seedUnitComesFromTheDualRouteLedger() throws IOException {
        String body = syncFromRegister();
        assertTrue(body.contains(
                        "NativeTextureBindings.current().activeUnit()"),
                "the seed's unit is read from NativeTextureBindings, the ledger"
                        + " both the manager route and the raw route write");
        assertTrue(body.contains(
                        "this.shell.resourceStore.activeTextureUnit ="),
                "the seed still assigns the excursion store's active unit");
    }

    @Test
    void seedNoLongerFilesUnderTheKeyUnit() throws IOException {
        String body = syncFromRegister();
        assertFalse(body.contains(
                        "activeTextureUnit = key.activeTextureUnit();"),
                "the seed must not unconditionally file the binding under the"
                        + " register key's unit: that unit is manager-route-only"
                        + " and goes stale under raw-route unit switches (the"
                        + " key's unit may only remain as the out-of-range"
                        + " fallback for a unit the key cannot hold)");
    }

    @Test
    void boundNameIsFiledUnderTheSeededUnit() throws IOException {
        String body = syncFromRegister();
        int assign = body.indexOf("this.shell.resourceStore.activeTextureUnit =");
        int bound = body.indexOf("register.boundTextureId()", assign);
        int filing = body.indexOf(
                "textureKey(this.shell.resourceStore.activeTextureUnit, GL_TEXTURE_2D)",
                bound);
        assertTrue(assign >= 0 && bound > assign && filing > bound,
                "the register's bound name is read after the unit seed and filed"
                        + " under the seeded (dual-route) unit");
    }
}
