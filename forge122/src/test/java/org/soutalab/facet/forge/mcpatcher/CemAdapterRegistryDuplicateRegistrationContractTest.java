package org.soutalab.facet.forge.mcpatcher;

import java.util.List;
import java.util.Map;

import net.minecraft.entity.passive.EntityCow;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract tests for duplicate CEM adapter registration: a model name and an
 * entity class each register once, and a refused registration changes
 * neither table (the name table and the entity-class table must not desync).
 */
class CemAdapterRegistryDuplicateRegistrationContractTest {

    /** Distinct entity class, never registered by the static table. */
    private static final class DuplicateNameProbe extends EntityCow {
        DuplicateNameProbe(net.minecraft.world.World world) {
            super(world);
        }
    }

    /** Distinct entity class, only ever offered with a null argument. */
    private static final class NullArgumentProbe extends EntityCow {
        NullArgumentProbe(net.minecraft.world.World world) {
            super(world);
        }
    }

    @Test
    void duplicateModelNameIsRefusedAndChangesNothing() {
        CemAdapterRegistry.Adapter cow = CemAdapterRegistry.adapterForModel("cow");
        int registered = CemAdapterRegistry.adapters().size();

        assertThrows(IllegalStateException.class, () -> CemAdapterRegistry.register(
                "cow", DuplicateNameProbe.class, Map.of("head", "probeHead")));

        assertSame(cow, CemAdapterRegistry.adapterForModel("cow"));
        assertEquals(registered, CemAdapterRegistry.adapters().size());
        // The probe class was not paired with "cow": it still resolves by
        // inheritance only, exactly once.
        assertEquals(List.of("cow"), CemAdapterRegistry.modelNamesForClass(DuplicateNameProbe.class));
    }

    @Test
    void duplicateEntityClassIsRefusedAndChangesNothing() {
        int registered = CemAdapterRegistry.adapters().size();

        assertThrows(IllegalStateException.class, () -> CemAdapterRegistry.register(
                "duplicate_class_probe", EntityCow.class, Map.of()));

        assertNull(CemAdapterRegistry.adapterForModel("duplicate_class_probe"));
        assertEquals(registered, CemAdapterRegistry.adapters().size());
        assertEquals(List.of("cow"), CemAdapterRegistry.modelNamesForClass(EntityCow.class));
    }

    @Test
    void nullArgumentsAreRefusedBeforeEitherTableChanges() {
        int registered = CemAdapterRegistry.adapters().size();

        assertThrows(NullPointerException.class, () -> CemAdapterRegistry.register(
                null, NullArgumentProbe.class, Map.of()));
        assertThrows(NullPointerException.class, () -> CemAdapterRegistry.register(
                "null_class_probe", null, Map.of()));
        assertThrows(NullPointerException.class, () -> CemAdapterRegistry.register(
                "null_fields_probe", NullArgumentProbe.class, null));

        assertEquals(registered, CemAdapterRegistry.adapters().size());
        assertFalse(CemAdapterRegistry.adapters().containsKey(null));
        assertNull(CemAdapterRegistry.adapterForModel("null_class_probe"));
        assertNull(CemAdapterRegistry.adapterForModel("null_fields_probe"));
        assertEquals(List.of("cow"), CemAdapterRegistry.modelNamesForClass(NullArgumentProbe.class));
    }
}
