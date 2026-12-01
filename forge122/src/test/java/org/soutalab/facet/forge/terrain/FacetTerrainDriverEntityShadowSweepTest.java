package org.soutalab.facet.forge.terrain;

import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The entity shadow supply sweep's per-candidate discipline (R-176 Slice 3,
 * ruling (c)/(d)/(f)): an entity the shadow camera finds renderable that the
 * main pass already drove is counted and never driven again; one the main
 * pass missed - including the first-person view entity, whose exclusion the
 * sweep lifts - is driven exactly once even when supplied twice; a throwing
 * drive or a throwing verdict costs that one entity its shadow and nothing
 * else; and with the verdict rejecting everything (the gate-off shape) the
 * sweep is pure no-op. The gate and the drive are seams here - the
 * production verdict (the render manager's shouldRender against the shadow
 * frustum) and the production drive (renderEntityStatic, with no outline or
 * multipass appends) are pinned in the seat test, because both need the
 * game. Stub entities are allocated without constructors: the sweep touches
 * nothing on the entity itself beyond identity, and a real constructor
 * would drag the Forge event bus into a unit test.
 */
class FacetTerrainDriverEntityShadowSweepTest {

    private static final class StubEntity extends Entity {
        /** The test gate's verdict for this entity. */
        boolean accepted;

        private StubEntity() {
            super(null);
        }

        @Override
        protected void entityInit() {
        }

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) {
        }

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) {
        }
    }

    private static StubEntity stub(boolean accepted) throws Exception {
        StubEntity entity = (StubEntity) unsafe().allocateInstance(StubEntity.class);
        entity.accepted = accepted;
        return entity;
    }

    private static Unsafe unsafe() throws Exception {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        return (Unsafe) theUnsafe.get(null);
    }

    private static Set<Entity> drivenSet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static FacetTerrainDriver.EntityShadowSweep sweep(
            Set<Entity> driven, Lane2CaptureSession session, List<Entity> drives) {
        return new FacetTerrainDriver.EntityShadowSweep(driven, session,
                entity -> ((StubEntity) entity).accepted, drives::add);
    }

    @Test
    void mainDrivenHitIsCountedAndNeverDrivenAgain() throws Exception {
        StubEntity entity = stub(true);
        Set<Entity> driven = drivenSet();
        driven.add(entity);
        List<Entity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(1L);
        FacetTerrainDriver.EntityShadowSweep sweep = sweep(driven, session, drives);

        FacetTerrainDriver.EntityShadowSweepOutcome outcome = sweep.sweep(List.of(entity));

        assertEquals(1L, outcome.frustumHits());
        assertEquals(1L, outcome.mainDriven());
        assertEquals(0L, outcome.driven());
        assertEquals(0L, outcome.failures());
        assertTrue(drives.isEmpty(), "the main pass' drive is the only drive this pass");
        assertEquals(1L, session.shadowEntitySweepFrustumHits());
        assertEquals(1L, session.shadowEntitySweepMainDriven());
        assertEquals(0L, session.shadowEntitySweepDriven());
    }

    @Test
    void undrivenHitOutsideTheMainFrustumIsDrivenExactlyOnceAcrossSupplies() throws Exception {
        // The sweep's whole reason to exist: this entity sits outside the
        // main camera's frustum (the main pass never drove it - the driven
        // set is empty) but the shadow camera's verdict accepts it.
        StubEntity entity = stub(true);
        Set<Entity> driven = drivenSet();
        List<Entity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(2L);
        FacetTerrainDriver.EntityShadowSweep sweep = sweep(driven, session, drives);

        sweep.sweep(List.of(entity));
        FacetTerrainDriver.EntityShadowSweepOutcome outcome = sweep.sweep(List.of(entity));

        assertEquals(1, drives.size(), "two supplies, one drive");
        assertSame(entity, drives.get(0));
        assertEquals(1L, outcome.driven());
        assertEquals(2L, session.shadowEntitySweepFrustumHits(),
                "both supplies are hits; the second is attributed to the driven side");
        assertEquals(1L, session.shadowEntitySweepDriven());
        assertTrue(driven.contains(entity), "the sweep marks its own drives in the driven set");
    }

    @Test
    void firstPersonViewEntityIsSuppliedByTheSweep() throws Exception {
        // Ruling (f)'s second difference: in first person the main drive
        // never drives the view entity (its own exclusion), so it is absent
        // from the driven set - and the sweep, which has no view-entity
        // exclusion at all, supplies it like any other undriven caster.
        StubEntity viewEntity = stub(true);
        Set<Entity> driven = drivenSet();
        List<Entity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(3L);
        FacetTerrainDriver.EntityShadowSweep sweep = sweep(driven, session, drives);

        FacetTerrainDriver.EntityShadowSweepOutcome outcome = sweep.sweep(List.of(viewEntity));

        assertEquals(List.of(viewEntity), drives, "the player casts a shadow too");
        assertEquals(1L, outcome.driven());
        assertEquals(1L, session.shadowEntitySweepDriven());
    }

    @Test
    void throwingDriveIsIsolatedAndTheSweepContinues() throws Exception {
        StubEntity bad = stub(true);
        StubEntity good = stub(true);
        List<Entity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(4L);
        FacetTerrainDriver.EntityShadowSweep sweep = new FacetTerrainDriver.EntityShadowSweep(
                drivenSet(), session, entity -> ((StubEntity) entity).accepted, entity -> {
                    if (entity == bad) {
                        throw new IllegalStateException("renderer blew up");
                    }
                    drives.add(entity);
                });

        FacetTerrainDriver.EntityShadowSweepOutcome outcome = sweep.sweep(List.of(bad, good));

        assertEquals(2L, outcome.frustumHits());
        assertEquals(1L, outcome.driven());
        assertEquals(1L, outcome.failures());
        assertEquals(List.of(good), drives, "the failure cost the bad caster its shadow, not the sweep");
        assertEquals(1L, session.shadowEntitySweepFailures());
        assertEquals(1L, session.shadowEntitySweepDriven());
    }

    @Test
    void throwingVerdictIsIsolatedAndNeverAHit() throws Exception {
        StubEntity bad = stub(true);
        StubEntity good = stub(true);
        List<Entity> drives = new ArrayList<>();
        FacetTerrainDriver.EntityShadowSweep sweep = new FacetTerrainDriver.EntityShadowSweep(
                drivenSet(), null, entity -> {
                    if (entity == bad) {
                        throw new IllegalStateException("verdict unreadable");
                    }
                    return ((StubEntity) entity).accepted;
                }, drives::add);

        FacetTerrainDriver.EntityShadowSweepOutcome outcome = sweep.sweep(List.of(bad, good));

        assertEquals(1L, outcome.frustumHits(), "a verdict that throws cannot be frustum-tested");
        assertEquals(1L, outcome.driven());
        assertEquals(1L, outcome.failures());
        assertEquals(List.of(good), drives);
    }

    @Test
    void gateOffShapeIsZeroActivity() throws Exception {
        StubEntity rejected = stub(false);
        StubEntity alsoRejected = stub(false);
        List<Entity> drives = new ArrayList<>();
        Lane2CaptureSession session = new Lane2CaptureSession(5L);
        FacetTerrainDriver.EntityShadowSweep sweep = sweep(drivenSet(), session, drives);

        FacetTerrainDriver.EntityShadowSweepOutcome outcome = sweep.sweep(List.of(rejected, alsoRejected));
        FacetTerrainDriver.EntityShadowSweepOutcome empty = sweep.sweep(List.of());

        assertEquals(FacetTerrainDriver.EntityShadowSweepOutcome.ZERO, outcome);
        assertEquals(FacetTerrainDriver.EntityShadowSweepOutcome.ZERO, empty);
        assertTrue(drives.isEmpty());
        assertEquals(0L, session.shadowEntitySweepFrustumHits());
        assertEquals(0L, session.shadowEntitySweepDriven());
        assertEquals(0L, session.shadowEntitySweepFailures());
    }
}
