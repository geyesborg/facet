package org.soutalab.facet.forge.mcpatcher;

import java.util.Map;

import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelZombie;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the CEM model-adapter registry (issue #429 §7 / D1 follow-up,
 * SHADOW-Q0020 item A): initial kind coverage and reflective part resolution.
 */
class CemAdapterRegistryTest {

    @Test
    void initialCoverageRegistersBipedAndQuadrupedKinds() {
        for (String kind : new String[] {"zombie", "skeleton", "enderman", "creeper", "pig", "cow",
                // q-facet-shadow-0037 coverage expansion
                "husk", "stray", "wither_skeleton", "zombie_villager", "zombie_pigman", "player",
                "sheep", "spider", "chicken", "wolf"}) {
            assertNotNull(CemAdapterRegistry.adapterForModel(kind), kind);
        }
        assertNull(CemAdapterRegistry.adapterForModel("unknown_kind"));
        assertNull(CemAdapterRegistry.adapterForModel(null));
    }

    @Test
    void bipedPartsResolveAgainstVanillaModelFields() {
        ModelZombie model = new ModelZombie();
        Map<String, ModelRenderer> parts = CemAdapterRegistry.resolveParts(
                model, CemAdapterRegistry.adapterForModel("zombie"));
        assertEquals(model.bipedHead, parts.get("head"));
        assertEquals(model.bipedBody, parts.get("body"));
        assertEquals(model.bipedRightArm, parts.get("arm_right"));
        assertEquals(model.bipedLeftLeg, parts.get("leg_left"));
    }

    @Test
    void resolvePartsSkipsUnresolvableKindsWithoutFailing() {
        assertTrue(CemAdapterRegistry.resolveParts(null, null).isEmpty());
        assertTrue(CemAdapterRegistry.resolveParts(new ModelZombie(), null).isEmpty());
    }
}
