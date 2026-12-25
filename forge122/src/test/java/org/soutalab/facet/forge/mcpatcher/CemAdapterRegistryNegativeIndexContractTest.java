package org.soutalab.facet.forge.mcpatcher;

import java.util.Map;

import net.minecraft.client.model.ModelBlaze;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelZombie;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A negative {@code field[index]} spelling in a CEM part table must skip
 * the part, like an out-of-range positive index. It used to resolve the
 * scalar field as if unindexed: {@code Integer.parseInt("-1")} succeeds,
 * the name strips to the bare field, and -1 is also
 * {@code resolveParts}' no-bracket sentinel, so {@code bipedHead[-1]}
 * (and any other negative) handed back the whole renderer for a part
 * that named no element of anything.
 */
class CemAdapterRegistryNegativeIndexContractTest {

    @Test
    void aNegativeIndexOnAScalarFieldSkipsThePart() {
        ModelZombie model = new ModelZombie();
        CemAdapterRegistry.Adapter adapter = new CemAdapterRegistry.Adapter("negative_index_probe",
                Map.of("head", "bipedHead[-1]",
                        "arm_right", "bipedRightArm[-2]",
                        "body", "bipedBody"));
        Map<String, ModelRenderer> parts = CemAdapterRegistry.resolveParts(model, adapter);
        assertFalse(parts.containsKey("head"), "bipedHead[-1] must not resolve as bipedHead");
        assertFalse(parts.containsKey("arm_right"), "bipedRightArm[-2] must not resolve as bipedRightArm");
        // The unindexed neighbour in the same table still resolves.
        assertSame(model.bipedBody, parts.get("body"));
        assertEquals(1, parts.size());
    }

    @Test
    void aNegativeIndexOnAnArrayFieldSkipsWhileElementZeroResolves() {
        ModelBlaze model = new ModelBlaze();
        CemAdapterRegistry.Adapter adapter = new CemAdapterRegistry.Adapter("negative_index_array_probe",
                Map.of("stick_negative", "blazeSticks[-1]",
                        "stick1", "blazeSticks[0]"));
        Map<String, ModelRenderer> parts = CemAdapterRegistry.resolveParts(model, adapter);
        assertFalse(parts.containsKey("stick_negative"));
        // Element zero is the registered blaze table's stick1.
        assertSame(CemAdapterRegistry.resolveParts(model, CemAdapterRegistry.adapterForModel("blaze"))
                .get("stick1"), parts.get("stick1"));
        assertEquals(1, parts.size());
    }

    @Test
    void anIndexOnAScalarFieldStillSkipsThePart() {
        // Neighbour pin: the non-negative indexed spelling against a
        // scalar field already skipped; only the negative form leaked
        // through the sentinel.
        ModelZombie model = new ModelZombie();
        CemAdapterRegistry.Adapter adapter = new CemAdapterRegistry.Adapter("scalar_index_probe",
                Map.of("head", "bipedHead[0]",
                        "body", "bipedBody"));
        Map<String, ModelRenderer> parts = CemAdapterRegistry.resolveParts(model, adapter);
        assertFalse(parts.containsKey("head"));
        assertSame(model.bipedBody, parts.get("body"));
    }
}
