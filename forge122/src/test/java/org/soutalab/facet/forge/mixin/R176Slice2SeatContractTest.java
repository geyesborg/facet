package org.soutalab.facet.forge.mixin;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The R-176 Slice 2 seats the unit tests cannot drive (NEON-R176-RULING-2026-12-01):
 * the sweep's seat inside the world pass' block-entity drive, the driven-set
 * bookkeeping in the terrain driver, and the gate in the pack access facade
 * are source shapes - the mixin only runs inside the game, and the driver
 * only walks a live world. These pins hold the ordering the ruling prescribes
 * (the sweep after both main drives, before the lightmap closes; the driven
 * set cleared before the pass' first drive; the gate's three conditions), so
 * a later refactor cannot quietly move the sweep somewhere its captures
 * would land in the wrong window or its gate would read an unfed state.
 */
class R176Slice2SeatContractTest {

    private static String source(String relative) throws IOException {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relative),
                Paths.get("src/main/java").resolve(relative),
                Paths.get("../forge122/src/main/java").resolve(relative),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    @Test
    void sweepRunsAfterBothMainDrivesAndBeforeTheLightmapCloses() throws IOException {
        String mixin = source("org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalAnchorMixin.java");
        int seat = mixin.indexOf("void sodium$renderTileEntities(");
        assertTrue(seat >= 0, "the block-entity seat was not found");
        int setTileEnd = mixin.indexOf("FramePassTimings.end(\"entSetTile\")", seat);
        int sweep = mixin.indexOf("facet$shadowSupplySweep(partialTicks, pass);", seat);
        int lightmap = mixin.indexOf("disableLightmap()", seat);
        assertTrue(setTileEnd > seat && sweep > setTileEnd && lightmap > sweep,
                "the sweep sits after the setTileEntities drive and before disableLightmap");
        int render = mixin.indexOf(
                "TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);", seat);
        int note = mixin.indexOf("noteMainPassBlockEntityDriven(te)", seat);
        assertTrue(render > seat && note > render,
                "the setTileEntities drive is recorded into the driven set");
    }

    @Test
    void sweepSeatBracketsTheDriveWithTheSessionSweep() throws IOException {
        String mixin = source("org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalAnchorMixin.java");
        int seat = mixin.indexOf("private void facet$shadowSupplySweep(");
        assertTrue(seat >= 0, "the sweep seat was not found");
        int session = mixin.indexOf("seatCaptureSession()", seat);
        int capture = mixin.indexOf("captureActiveAny()", seat);
        int gate = mixin.indexOf("shadowSupplyCameraOrNull()", seat);
        int begin = mixin.indexOf("beginShadowSupplySweep()", seat);
        int drive = mixin.indexOf("renderShadowSupplyBlockEntities(", seat);
        int end = mixin.indexOf("endShadowSupplySweep()", seat);
        assertTrue(session > seat && capture > seat && gate > seat
                        && begin > gate && drive > begin && end > drive,
                "the seat reads the session and the gate before opening the sweep bracket,"
                        + " and closes the bracket after the drive");
    }

    @Test
    void driverClearsTheDrivenSetBeforeThePassFirstDrive() throws IOException {
        String driver = source("org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        int seat = driver.indexOf("public void renderBlockEntities(ICamera camera, float partialTicks)");
        assertTrue(seat >= 0, "the block-entity drive was not found");
        int clear = driver.indexOf("mainDrivenBlockEntities.clear();", seat);
        int render = driver.indexOf("TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);", seat);
        assertTrue(clear > seat && render > clear,
                "the driven set is cleared at the pass head, before any drive can record into it");
        assertTrue(driver.contains("Collections.newSetFromMap(new IdentityHashMap<>())"),
                "the driven set is identity-based (ruling (d))");
        assertTrue(driver.contains("renderShadowSupplyBlockEntities(")
                        && driver.contains("sweepShadowSupply("),
                "the sweep and its injectable core are present");
    }

    @Test
    void gateReadsThePendingFeedAndThePlansShadowDirectives() throws IOException {
        String access = source("org/soutalab/facet/forge/ui/ShaderPackAccess.java");
        int seat = access.indexOf("shadowSupplyCameraOrNull()");
        assertTrue(seat >= 0, "the sweep gate was not found");
        int pending = access.indexOf("if (passFeedPending)", seat);
        int directives = access.indexOf("entitiesOnly ? shadow.renderEntities() : shadow.renderBlockEntities()", seat);
        int camera = access.indexOf("ShadowFrustumCamera.of(", seat);
        assertTrue(access.contains("shadow.entityCullDistance(state.shadowDistance)"));
        // q-facet-shadow-0086: the two sweeps resolve through their own
        // multipliers - the block-entity sweep through the terrain gate,
        // never through the entity gate (the Complementary all-zero defect).
        assertTrue(access.contains("shadow.terrainCullDistance(state.shadowDistance)"),
                "the block-entity sweep resolves its supply distance through terrainCullDistance");
        assertTrue(access.contains("entitiesOnly\n                            ? shadow.entityCullDistance(state.shadowDistance)\n                            : shadow.terrainCullDistance(state.shadowDistance)"),
                "the gate dispatches the supply distance on the sweep mode");
        assertTrue(pending > seat && directives > pending && camera > directives,
                "the gate refuses an unfed state, then requires a shadow pass asking for"
                        + " casters, then builds the camera over the fed state");
    }
}
