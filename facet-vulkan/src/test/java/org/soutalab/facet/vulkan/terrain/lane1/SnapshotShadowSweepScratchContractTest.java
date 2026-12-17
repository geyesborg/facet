package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822 (Fly/upload tail): {@link SnapshotPackTerrainDriver} kept a 24-double
 * shadow sweep scratch, but {@link TerrainCullStage#shadowPlaneSweep} only
 * reuses a scratch of {@code SHADOW_SWEEP_TABLE_LENGTH} (71) doubles - so the
 * reuse branch never fired and every sweep on the pack shadow path (per
 * shadow pass, plus every {@code hasShadowTranslucentSections} call)
 * allocated a fresh 71-double table. These tests execute the production
 * driver and judge by observable state: the driver's scratch must be the
 * full table length, and a sweep computed through the driver must return
 * that very scratch instance instead of a new array.
 */
class SnapshotShadowSweepScratchContractTest {

    private static double[] driverScratch(SnapshotPackTerrainDriver driver) throws Exception {
        Field field = SnapshotPackTerrainDriver.class.getDeclaredField("shadowPlaneSweepScratch");
        field.setAccessible(true);
        return (double[]) field.get(driver);
    }

    private static PackTerrainSnapshot snapshot() {
        float[] coefficients = new float[FrustumPlanes.FLOAT_COUNT];
        // A simple perspective-like frustum: left/right/bottom/top planes with
        // unit normals facing inward, near/far along -z.
        // LEFT: x + z >= -1 style planes are unnecessary here; the sweep only
        // reads coefficients, so any finite table exercises the code path.
        coefficients[0] = 1.0f;
        coefficients[3] = 10.0f;
        coefficients[4] = -1.0f;
        coefficients[7] = 10.0f;
        coefficients[9] = 1.0f;
        coefficients[11] = 10.0f;
        coefficients[13] = -1.0f;
        coefficients[15] = 10.0f;
        coefficients[18] = -1.0f;
        coefficients[19] = 10.0f;
        coefficients[22] = 1.0f;
        coefficients[23] = 100.0f;
        FrustumPlanes frustum = FrustumPlanes.of(coefficients);
        CameraPose pose = new CameraPose(0.0, 64.0, 0.0, 0.0f, 0.0f);
        PackTerrainSnapshot.ViewSnapshot main =
                new PackTerrainSnapshot.ViewSnapshot(pose, frustum, 0.0f, 1L);
        PackTerrainSnapshot.ViewSnapshot shadow =
                new PackTerrainSnapshot.ViewSnapshot(pose, frustum, 32.0f, 1L);
        return new PackTerrainSnapshot(
                1L, 0, TerrainSectionStore.SlotTableSnapshot.EMPTY,
                main, shadow, null, 32.0f, null, null);
    }

    @Test
    @DisplayName("driver scratch is sized to the full shadow sweep table")
    void scratchIsFullTableLength() throws Exception {
        SnapshotPackTerrainDriver driver =
                new SnapshotPackTerrainDriver(snapshot(), (stream, kind, packed, offset, count) -> { });
        assertEquals(TerrainCullStage.SHADOW_SWEEP_TABLE_LENGTH, driverScratch(driver).length,
                "a shorter scratch can never take the reuse branch in shadowPlaneSweep");
    }

    @Test
    @DisplayName("sweep through the driver reuses its scratch instead of allocating a table")
    void sweepReusesScratch() throws Exception {
        SnapshotPackTerrainDriver driver =
                new SnapshotPackTerrainDriver(snapshot(), (stream, kind, packed, offset, count) -> { });
        double[] scratch = driverScratch(driver);
        Method sweep = SnapshotPackTerrainDriver.class
                .getDeclaredMethod("computeShadowPlaneSweep",
                        PackTerrainSnapshot.ViewSnapshot.class, PackTerrainSnapshot.ViewSnapshot.class);
        sweep.setAccessible(true);
        PackTerrainSnapshot snap = snapshot();
        Object first = sweep.invoke(driver, snap.shadowView(), snap.mainView());
        assertSame(scratch, first,
                "the sweep must write into the driver scratch, not a fresh double[71]");
        Object second = sweep.invoke(driver, snap.shadowView(), snap.mainView());
        assertSame(scratch, second, "repeated sweeps keep reusing the same scratch");
        assertTrue(((double[]) first).length >= TerrainCullStage.SHADOW_SWEEP_TABLE_LENGTH);
    }
}
