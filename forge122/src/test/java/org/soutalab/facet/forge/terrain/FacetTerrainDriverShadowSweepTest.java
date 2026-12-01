package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shadow supply sweep's per-candidate discipline (R-176 Slice 2, ruling
 * (c)/(d)): a block entity inside the shadow frustum that the main pass
 * already drove is counted and never driven again; one the main pass missed
 * is driven exactly once even when two candidate sources supply it; a
 * throwing drive or a throwing render box costs that one block entity its
 * shadow and nothing else; and with the shadow camera rejecting everything
 * (the gate-off shape) the sweep is pure no-op. The drive is a recording
 * seam here - the production drive is the vanilla dispatcher's own render,
 * whose batch bracket the seat test pins in the driver source.
 */
class FacetTerrainDriverShadowSweepTest {

    /** A culling camera that accepts exactly the boxes intersecting one region. */
    private static final class RegionCamera implements ICamera {
        private final AxisAlignedBB region;

        RegionCamera(AxisAlignedBB region) {
            this.region = region;
        }

        @Override
        public void setPosition(double x, double y, double z) {
        }

        @Override
        public boolean isBoundingBoxInFrustum(AxisAlignedBB box) {
            return box.maxX >= region.minX && box.minX <= region.maxX
                    && box.maxY >= region.minY && box.minY <= region.maxY
                    && box.maxZ >= region.minZ && box.minZ <= region.maxZ;
        }
    }

    private static class StubTileEntity extends TileEntity {
        private final AxisAlignedBB box;
        private final boolean passVisible;

        StubTileEntity(AxisAlignedBB box, boolean passVisible) {
            this.box = box;
            this.passVisible = passVisible;
        }

        @Override
        public AxisAlignedBB getRenderBoundingBox() {
            return box;
        }

        @Override
        public boolean shouldRenderInPass(int pass) {
            return passVisible;
        }
    }

    private static final class ThrowingBoxTileEntity extends TileEntity {
        @Override
        public AxisAlignedBB getRenderBoundingBox() {
            throw new IllegalStateException("box unreadable");
        }
    }

    private static final AxisAlignedBB SHADOW_REGION = new AxisAlignedBB(0, 0, 0, 32, 32, 32);
    private static final AxisAlignedBB INSIDE = new AxisAlignedBB(4, 4, 4, 5, 5, 5);
    private static final AxisAlignedBB OUTSIDE = new AxisAlignedBB(100, 100, 100, 101, 101, 101);

    private static Set<TileEntity> drivenSet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    @Test
    void mainDrivenHitIsCountedAndNeverDrivenAgain() {
        StubTileEntity te = new StubTileEntity(INSIDE, true);
        Set<TileEntity> driven = drivenSet();
        driven.add(te);
        List<TileEntity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(1L);
        FacetTerrainDriver.ShadowSweep sweep = new FacetTerrainDriver.ShadowSweep(
                new RegionCamera(SHADOW_REGION), 0, driven, session, drives::add);

        sweep.considerIndexed(List.of(te));

        FacetTerrainDriver.ShadowSweepOutcome outcome = sweep.outcome();
        assertEquals(1L, outcome.frustumHits());
        assertEquals(1L, outcome.mainDriven());
        assertEquals(0L, outcome.driven());
        assertEquals(0L, outcome.failures());
        assertTrue(drives.isEmpty(), "the main pass' drive is the only drive this pass");
        assertEquals(1L, session.shadowSweepFrustumHits());
        assertEquals(1L, session.shadowSweepMainDriven());
        assertEquals(0L, session.shadowSweepDriven());
    }

    @Test
    void undrivenHitOutsideTheMainFrustumIsDrivenExactlyOnceAcrossSources() {
        // The sweep's whole reason to exist: this block entity sits outside
        // the main camera's frustum (the main pass never drove it - the
        // driven set is empty) but inside the shadow camera's region.
        StubTileEntity te = new StubTileEntity(INSIDE, true);
        Set<TileEntity> driven = drivenSet();
        List<TileEntity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(2L);
        FacetTerrainDriver.ShadowSweep sweep = new FacetTerrainDriver.ShadowSweep(
                new RegionCamera(SHADOW_REGION), 0, driven, session, drives::add);

        sweep.considerIndexed(List.of(te));
        sweep.considerIndexed(List.of(te));

        FacetTerrainDriver.ShadowSweepOutcome outcome = sweep.outcome();
        assertEquals(1, drives.size(), "two sources, one drive");
        assertSame(te, drives.get(0));
        assertEquals(1L, outcome.driven());
        assertEquals(2L, session.shadowSweepFrustumHits(),
                "both supplies are hits; the second is attributed to the driven side");
        assertEquals(1L, session.shadowSweepDriven());
        assertTrue(driven.contains(te), "the sweep marks its own drives in the driven set");
    }

    @Test
    void throwingDriveIsIsolatedAndTheSweepContinues() {
        StubTileEntity bad = new StubTileEntity(INSIDE, true);
        StubTileEntity good = new StubTileEntity(new AxisAlignedBB(8, 8, 8, 9, 9, 9), true);
        List<TileEntity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(3L);
        FacetTerrainDriver.ShadowSweep sweep = new FacetTerrainDriver.ShadowSweep(
                new RegionCamera(SHADOW_REGION), 0, drivenSet(), session, te -> {
                    if (te == bad) {
                        throw new IllegalStateException("renderer blew up");
                    }
                    drives.add(te);
                });

        sweep.considerIndexed(List.of(bad, good));

        FacetTerrainDriver.ShadowSweepOutcome outcome = sweep.outcome();
        assertEquals(2L, outcome.frustumHits());
        assertEquals(1L, outcome.driven());
        assertEquals(1L, outcome.failures());
        assertEquals(List.of(good), drives, "the failure cost the bad caster its shadow, not the sweep");
        assertEquals(1L, session.shadowSweepFailures());
        assertEquals(1L, session.shadowSweepDriven());
    }

    @Test
    void throwingRenderBoxIsIsolatedAndNeverAHit() {
        ThrowingBoxTileEntity bad = new ThrowingBoxTileEntity();
        StubTileEntity good = new StubTileEntity(INSIDE, true);
        List<TileEntity> drives = new ArrayList<>();
        FacetTerrainDriver.ShadowSweep sweep = new FacetTerrainDriver.ShadowSweep(
                new RegionCamera(SHADOW_REGION), 0, drivenSet(), null, drives::add);

        sweep.considerIndexed(List.of(bad, good));

        FacetTerrainDriver.ShadowSweepOutcome outcome = sweep.outcome();
        assertEquals(1L, outcome.frustumHits(), "a box that throws cannot be frustum-tested");
        assertEquals(1L, outcome.driven());
        assertEquals(1L, outcome.failures());
        assertEquals(List.of(good), drives);
    }

    @Test
    void gateOffShapeIsZeroActivity() {
        StubTileEntity outside = new StubTileEntity(OUTSIDE, true);
        StubTileEntity wrongPass = new StubTileEntity(INSIDE, false);
        List<TileEntity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(4L);
        FacetTerrainDriver.ShadowSweep sweep = new FacetTerrainDriver.ShadowSweep(
                new RegionCamera(SHADOW_REGION), 0, drivenSet(), session, drives::add);

        sweep.considerIndexed(List.of(outside, wrongPass));
        sweep.considerIndexed(List.of());

        FacetTerrainDriver.ShadowSweepOutcome outcome = sweep.outcome();
        assertEquals(FacetTerrainDriver.ShadowSweepOutcome.ZERO, outcome);
        assertTrue(drives.isEmpty());
        assertEquals(0L, session.shadowSweepFrustumHits());
        assertEquals(0L, session.shadowSweepDriven());
        assertEquals(0L, session.shadowSweepFailures());
    }
}
