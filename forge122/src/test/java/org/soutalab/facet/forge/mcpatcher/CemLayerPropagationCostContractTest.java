package org.soutalab.facet.forge.mcpatcher;

import java.lang.management.ManagementFactory;
import java.util.Map;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelSheep1;
import net.minecraft.client.model.ModelSheep2;
import net.minecraft.client.model.ModelSlime;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.entity.passive.EntityCow;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Layer propagation runs once per layered entity per frame, so it must not repeat the reflective
 * search over every adapter: that search fails on almost every field it asks for, and each failure
 * threw exceptions and wrote a debug line.
 */
class CemLayerPropagationCostContractTest {

    /** Two maps of a handful of parts fit well inside this; one repeated search takes far more. */
    private static final long BYTES_PER_CALL = 8_192;
    /** A layer model never seen before may build its part maps once, but must not throw its way through. */
    private static final long BYTES_PER_NEW_MODEL = 131_072;

    /** A model with fields no built-in adapter names. */
    private static final class ProbeModel extends ModelBase {
        final ModelRenderer probePartA = new ModelRenderer(this);
        final ModelRenderer probePartB = new ModelRenderer(this);
    }

    /** Probe subclass for the registration pin; never instantiated. */
    private static final class ProbeCow extends EntityCow {
        ProbeCow(net.minecraft.world.World world) {
            super(world);
        }
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean())
                .getCurrentThreadAllocatedBytes();
    }

    private static int propagate(ModelBase main, ModelBase layer) {
        return CemLayerPropagation.propagate(main, layer, CemAdapterRegistry.sharedAdapter(main, layer));
    }

    @Test
    void repeatedPropagationDoesNotSearchTheAdaptersAgain() {
        // The sheep and its wool: the vanilla pair that takes this path for every sheep in view.
        ModelSheep2 sheep = new ModelSheep2();
        ModelSheep1 wool = new ModelSheep1();
        assertTrue(propagate(sheep, wool) >= 6);
        for (int i = 0; i < 200; i++) {
            propagate(sheep, wool);
        }
        long before = allocated();
        for (int i = 0; i < 200; i++) {
            propagate(sheep, wool);
        }
        long perCall = (allocated() - before) / 200;
        assertTrue(perCall <= BYTES_PER_CALL, "bytes per propagation: " + perCall);
    }

    @Test
    void newModelInstancesReuseTheFieldLookups() {
        // Armour models from mods may be a new instance every frame.
        ModelZombie main = new ModelZombie();
        ModelBiped[] layers = new ModelBiped[100];
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new ModelBiped();
        }
        propagate(main, layers[0]);
        long before = allocated();
        for (int i = 1; i < layers.length; i++) {
            assertTrue(propagate(main, layers[i]) >= 6);
        }
        long perModel = (allocated() - before) / (layers.length - 1);
        assertTrue(perModel <= BYTES_PER_NEW_MODEL, "bytes per new layer model: " + perModel);
    }

    @Test
    void poseIsReadFromTheLiveRenderersEveryTime() {
        ModelZombie main = new ModelZombie();
        ModelBiped layer = new ModelBiped();
        main.bipedHead.rotateAngleX = 0.25f;
        propagate(main, layer);
        assertEquals(0.25f, layer.bipedHead.rotateAngleX);

        // A model may replace a part after the pair was first seen.
        main.bipedHead = new ModelRenderer(main);
        layer.bipedHead = new ModelRenderer(layer);
        main.bipedHead.rotateAngleX = 0.75f;
        propagate(main, layer);
        assertEquals(0.75f, layer.bipedHead.rotateAngleX);
    }

    @Test
    void pairsWithoutASharedPartStayNullAndRegisterIsHonoured() {
        ModelSheep2 sheep = new ModelSheep2();
        assertNull(CemAdapterRegistry.sharedAdapter(sheep, new ModelSlime(16)));

        ProbeModel first = new ProbeModel();
        ProbeModel second = new ProbeModel();
        assertNull(CemAdapterRegistry.sharedAdapter(first, second));
        assertNull(CemAdapterRegistry.sharedAdapter(first, second));

        // A kind registered after the pair was seen is a candidate on the next call.
        CemAdapterRegistry.register("layer_cost_probe", ProbeCow.class,
                Map.of("a", "probePartA", "b", "probePartB"));
        CemAdapterRegistry.Adapter picked = CemAdapterRegistry.sharedAdapter(first, second);
        assertSame(CemAdapterRegistry.adapterForModel("layer_cost_probe"), picked);
        first.probePartA.rotationPointY = 5.0f;
        assertEquals(2, propagate(first, second));
        assertEquals(5.0f, second.probePartA.rotationPointY);
    }
}
