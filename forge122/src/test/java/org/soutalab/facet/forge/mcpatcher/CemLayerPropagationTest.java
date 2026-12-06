package org.soutalab.facet.forge.mcpatcher;

import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelZombie;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the CEM layer propagation operations (SHADOW-Q0036 rows 5/6,
 * q-facet-shadow-0037 residual): the six copyModelAngles quantities and the three
 * setModelAttributes quantities, main model -&gt; layer model.
 */
class CemLayerPropagationTest {

    @Test
    void propagateCopiesSixQuantitiesPerSharedPartAndThreeAttributes() {
        ModelZombie main = new ModelZombie();
        main.bipedHead.rotateAngleX = 0.11f;
        main.bipedHead.rotateAngleY = 0.22f;
        main.bipedHead.rotateAngleZ = 0.33f;
        main.bipedHead.rotationPointX = 1.0f;
        main.bipedHead.rotationPointY = 2.0f;
        main.bipedHead.rotationPointZ = 3.0f;
        main.swingProgress = 0.75f;
        main.isRiding = true;
        main.isChild = false;

        ModelBiped layer = new ModelBiped();
        int propagated = CemLayerPropagation.propagate(main, layer,
                CemAdapterRegistry.sharedAdapter(main, layer));

        assertTrue(propagated >= 6, "biped parts shared: " + propagated);
        assertEquals(0.11f, layer.bipedHead.rotateAngleX);
        assertEquals(0.22f, layer.bipedHead.rotateAngleY);
        assertEquals(0.33f, layer.bipedHead.rotateAngleZ);
        assertEquals(1.0f, layer.bipedHead.rotationPointX);
        assertEquals(2.0f, layer.bipedHead.rotationPointY);
        assertEquals(3.0f, layer.bipedHead.rotationPointZ);
        assertEquals(0.75f, layer.swingProgress);
        assertTrue(layer.isRiding);
        assertFalse(layer.isChild);
    }

    @Test
    void propagateIsNoOpForSelfNullAndUnrelatedModels() {
        ModelZombie main = new ModelZombie();
        assertEquals(0, CemLayerPropagation.propagate(main, main,
                CemAdapterRegistry.adapterForModel("zombie")));
        assertEquals(0, CemLayerPropagation.propagate(null, new ModelBiped(),
                CemAdapterRegistry.adapterForModel("zombie")));
        assertEquals(0, CemLayerPropagation.propagate(main, null,
                CemAdapterRegistry.adapterForModel("zombie")));
        assertEquals(0, CemLayerPropagation.propagate(main, new ModelBiped(), null));
    }

    @Test
    void runtimePropagationRequiresCemDrivenMainModel() {
        // No CemRenderRuntime.apply has run for this instance, so the seat must not
        // disturb vanilla layer behaviour.
        ModelZombie main = new ModelZombie();
        main.bipedHead.rotateAngleX = 0.5f;
        ModelBiped layer = new ModelBiped();
        assertEquals(0, CemRenderRuntime.propagateToLayer(main, layer));
        assertEquals(0.0f, layer.bipedHead.rotateAngleX);
    }
}
