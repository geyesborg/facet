package org.soutalab.facet.forge.mcpatcher;

import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.cem.CemModelParser;
import org.soutalab.facet.core.cem.CemProgram;
import org.soutalab.facet.core.cem.CemState;
import org.soutalab.facet.core.cem.CemVariableType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Executes {@link CemRenderRuntime#stateFor} - the per-entity CEM state lookup behind the
 * {@code RenderLivingBase} mixin seat - with real world-less entities and a real parsed
 * {@link CemProgram}.
 *
 * <p>{@code Entity.equals}/{@code hashCode} compare entity ids, not instances, so the
 * {@code WeakHashMap}-backed state table can answer a lookup for a new entity with a stale
 * entry stored under a dead entity that carried the same id. These tests pin that the
 * identity guard drops such a stale mapping while the neighbours keep working: the same
 * entity retains its state, distinct ids never collide, a program reload still recreates
 * the state, and {@link CemRenderRuntime#invalidateAll} still drops everything.</p>
 */
class CemRenderRuntimeEntityKeyContractTest {

    private static final String JEM = """
            {
              "models": [
                { "part": "head", "id": "h" }
              ]
            }
            """;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void resetRuntime() {
        CemRenderRuntime.invalidateAll();
    }

    private static CemProgram program() {
        return CemModelParser.parse("test", JEM);
    }

    private static EntityZombie zombie(int entityId) {
        EntityZombie entity = new EntityZombie(null);
        entity.setEntityId(entityId);
        return entity;
    }

    @Test
    void sameEntityKeepsItsStateAcrossCalls() {
        CemProgram program = program();
        EntityZombie entity = zombie(10);

        CemRenderRuntime.Entry first = CemRenderRuntime.stateFor(entity, program);
        assertSame(first, CemRenderRuntime.stateFor(entity, program),
                "a second lookup for the same instance must return the same entry");
        assertSame(first.state(), CemRenderRuntime.stateFor(entity, program).state());
        assertSame(entity, first.entityRef().get());
    }

    @Test
    void distinctEntityIdsGetDistinctStates() {
        CemProgram program = program();
        EntityZombie a = zombie(10);
        EntityZombie b = zombie(11);

        CemState stateA = CemRenderRuntime.stateFor(a, program).state();
        CemState stateB = CemRenderRuntime.stateFor(b, program).state();
        assertNotSame(stateA, stateB);
        assertSame(stateA, CemRenderRuntime.stateFor(a, program).state(),
                "b's entry must not disturb a's");
        assertSame(stateB, CemRenderRuntime.stateFor(b, program).state());
    }

    @Test
    void recycledEntityIdDoesNotInheritTheDeadEntitysState() {
        CemProgram program = program();
        EntityZombie dead = zombie(7);
        CemState deadState = CemRenderRuntime.stateFor(dead, program).state();
        deadState.set(0, CemVariableType.RX, 1.25f);

        // The hazard premise: a new instance reusing the id is equals/hashCode-equal to the
        // dead one, so the WeakHashMap lookup returns the stale mapping.
        EntityZombie fresh = zombie(7);
        assertEquals(dead, fresh, "entity equality is id-based");
        assertEquals(dead.hashCode(), fresh.hashCode());

        CemRenderRuntime.Entry freshEntry = CemRenderRuntime.stateFor(fresh, program);
        assertNotSame(deadState, freshEntry.state(),
                "the recycled id must not inherit the dead entity's CEM state");
        assertEquals(0.0f, freshEntry.state().get(0, CemVariableType.RX),
                "the fresh state starts at the program's base transforms, not the dead pose");
        assertSame(freshEntry, CemRenderRuntime.stateFor(fresh, program),
                "the fresh entity keeps its own state afterwards");
    }

    @Test
    void staleLookupIsSelfHealingInBothDirections() {
        CemProgram program = program();
        EntityZombie first = zombie(9);
        CemState firstState = CemRenderRuntime.stateFor(first, program).state();
        EntityZombie second = zombie(9);
        CemState secondState = CemRenderRuntime.stateFor(second, program).state();
        assertNotSame(firstState, secondState);

        // The table is now keyed by the second instance: a late render of the first instance
        // must not get the second's state back either.
        CemState firstAgain = CemRenderRuntime.stateFor(first, program).state();
        assertNotSame(firstState, firstAgain);
        assertNotSame(secondState, firstAgain);
        assertSame(firstAgain, CemRenderRuntime.stateFor(first, program).state());
    }

    @Test
    void programReloadStillRecreatesTheStateForTheSameEntity() {
        EntityZombie entity = zombie(12);
        CemProgram reloaded = program();
        CemState before = CemRenderRuntime.stateFor(entity, program()).state();
        CemState after = CemRenderRuntime.stateFor(entity, reloaded).state();
        assertNotSame(before, after,
                "a new loaded program instance still replaces the entity's state");
        assertSame(after, CemRenderRuntime.stateFor(entity, reloaded).state(),
                "and the state is then kept while that program stays loaded");
    }

    @Test
    void invalidateAllDropsAllStates() {
        CemProgram program = program();
        EntityZombie entity = zombie(13);
        CemState before = CemRenderRuntime.stateFor(entity, program).state();

        CemRenderRuntime.invalidateAll();

        CemRenderRuntime.Entry after = CemRenderRuntime.stateFor(entity, program);
        assertNotSame(before, after.state());
        assertSame(entity, after.entityRef().get());
    }
}
