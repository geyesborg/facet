package org.soutalab.facet.forge.mcpatcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.passive.EntityCow;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract tests for blank CEM adapter registration: a blank model name can
 * never be looked up by its {@code .jem} file stem, yet registering one still
 * claimed the entity class and blocked the kind's real registration as a
 * duplicate. A null or blank part id / field name can never resolve either,
 * and a null field name threw out of {@code resolveParts} — so one such entry
 * broke every {@code sharedAdapter} pick instead of staying failure-isolated
 * to its own kind. Both are refused before either table changes.
 */
class CemAdapterRegistryBlankRegistrationContractTest {

    /** Distinct entity class, only ever offered with a blank model name. */
    private static final class BlankNameProbe extends EntityCow {
        BlankNameProbe(net.minecraft.world.World world) {
            super(world);
        }
    }

    /** Distinct entity class, only ever offered with a bad part entry. */
    private static final class BlankPartProbe extends EntityCow {
        BlankPartProbe(net.minecraft.world.World world) {
            super(world);
        }
    }

    @Test
    void blankModelNameIsRefusedAndClaimsNothing() {
        int registered = CemAdapterRegistry.adapters().size();

        assertThrows(IllegalArgumentException.class, () -> CemAdapterRegistry.register(
                "", BlankNameProbe.class, Map.of("head", "head")));
        assertThrows(IllegalArgumentException.class, () -> CemAdapterRegistry.register(
                "  ", BlankNameProbe.class, Map.of("head", "head")));

        assertEquals(registered, CemAdapterRegistry.adapters().size());
        assertNull(CemAdapterRegistry.adapterForModel(""));
        // The probe class was not claimed: it still resolves by inheritance only.
        assertEquals(List.of("cow"), CemAdapterRegistry.modelNamesForClass(BlankNameProbe.class));
    }

    @Test
    void nullOrBlankPartEntryIsRefusedAndClaimsNothing() {
        int registered = CemAdapterRegistry.adapters().size();
        Map<String, String> nullField = new HashMap<>();
        nullField.put("head", null);
        Map<String, String> nullPart = new HashMap<>();
        nullPart.put(null, "head");

        assertThrows(IllegalArgumentException.class, () -> CemAdapterRegistry.register(
                "blank_part_probe", BlankPartProbe.class, nullField));
        assertThrows(IllegalArgumentException.class, () -> CemAdapterRegistry.register(
                "blank_part_probe", BlankPartProbe.class, nullPart));
        assertThrows(IllegalArgumentException.class, () -> CemAdapterRegistry.register(
                "blank_part_probe", BlankPartProbe.class, Map.of(" ", "head")));
        assertThrows(IllegalArgumentException.class, () -> CemAdapterRegistry.register(
                "blank_part_probe", BlankPartProbe.class, Map.of("head", "\t")));

        assertEquals(registered, CemAdapterRegistry.adapters().size());
        assertNull(CemAdapterRegistry.adapterForModel("blank_part_probe"));
        assertEquals(List.of("cow"), CemAdapterRegistry.modelNamesForClass(BlankPartProbe.class));
    }

    @Test
    void adapterItselfRefusesABadPartEntry() {
        Map<String, String> nullField = new HashMap<>();
        nullField.put("head", null);

        assertThrows(IllegalArgumentException.class,
                () -> new CemAdapterRegistry.Adapter("probe", nullField));
        assertThrows(IllegalArgumentException.class,
                () -> new CemAdapterRegistry.Adapter("probe", Map.of("head", " ")));
        assertThrows(NullPointerException.class,
                () -> new CemAdapterRegistry.Adapter("probe", null));
        assertEquals(Map.of("head", "head"),
                new CemAdapterRegistry.Adapter("probe", Map.of("head", "head")).partFields(),
                "a well-formed part table still freezes as before");
    }
}
