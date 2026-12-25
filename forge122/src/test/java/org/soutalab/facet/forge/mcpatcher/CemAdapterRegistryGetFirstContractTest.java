package org.soutalab.facet.forge.mcpatcher;

import java.util.List;
import java.util.Map;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.entity.monster.EntityCaveSpider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the get-first probes in {@link CemAdapterRegistry}
 * (#1822 seat 116): model-name and field lookups probe the
 * ConcurrentHashMap caches with get() before computeIfAbsent, so the
 * steady-state per-entity asks skip the bin-head monitor and the
 * capturing lambda. The answers must not move: same cached list instance,
 * exact-class-first subclass order, unregistered classes empty, and a
 * missing part field stays a remembered miss that resolveParts skips.
 */
class CemAdapterRegistryGetFirstContractTest {

    private static final class ProbeModel extends ModelBase {
        final ModelRenderer probeHead = new ModelRenderer(this);
    }

    @Test
    void modelNamesKeepSubclassOrderAndCachedIdentity() {
        List<String> first = CemAdapterRegistry.modelNamesForClass(EntityCaveSpider.class);
        assertEquals(List.of("cave_spider", "spider"), first);
        // The probe returns the stored list itself, not a re-resolved copy.
        assertSame(first, CemAdapterRegistry.modelNamesForClass(EntityCaveSpider.class));
        assertEquals("cave_spider", CemAdapterRegistry.modelNamesForClass(EntityCaveSpider.class).get(0));
    }

    @Test
    void unregisteredAndNullClassesStayEmpty() {
        assertTrue(CemAdapterRegistry.modelNamesForClass(String.class).isEmpty());
        assertSame(CemAdapterRegistry.modelNamesForClass(String.class),
                CemAdapterRegistry.modelNamesForClass(String.class));
        assertTrue(CemAdapterRegistry.modelNamesForClass(null).isEmpty());
        assertTrue(CemAdapterRegistry.modelNamesForEntity(null).isEmpty());
    }

    @Test
    void resolvePartsKeepsHitsAndRememberedMisses() {
        ProbeModel model = new ProbeModel();
        CemAdapterRegistry.Adapter adapter = new CemAdapterRegistry.Adapter("probe",
                Map.of("head", "probeHead", "missing", "noSuchField"));
        Map<String, ModelRenderer> first = CemAdapterRegistry.resolveParts(model, adapter);
        assertEquals(Map.of("head", model.probeHead), first);
        // Second ask rides the remembered hit and the remembered miss alike.
        assertEquals(first, CemAdapterRegistry.resolveParts(model, adapter));
    }
}
