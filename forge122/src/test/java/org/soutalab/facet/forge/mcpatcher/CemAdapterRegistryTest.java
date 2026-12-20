package org.soutalab.facet.forge.mcpatcher;

import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.model.ModelCow;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelSpider;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelWitch;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.entity.monster.EntityCaveSpider;
import net.minecraft.entity.monster.EntitySpider;
import net.minecraft.entity.monster.EntityWitch;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.entity.passive.EntityVillager;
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
                "sheep", "spider", "chicken", "wolf",
                // subclass kinds (issue #2456)
                "cave_spider", "mooshroom",
                // villager/witch batch (issue #2619)
                "villager", "witch"}) {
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

    @Test
    void subclassKindsShareTheParentPartTable() {
        // Issue #2456: cave_spider/mooshroom render with ModelSpider/ModelCow, so their
        // adapters carry the same part table as spider/cow under their own kind name.
        assertEquals(CemAdapterRegistry.adapterForModel("spider").partFields(),
                CemAdapterRegistry.adapterForModel("cave_spider").partFields());
        assertEquals(CemAdapterRegistry.adapterForModel("cow").partFields(),
                CemAdapterRegistry.adapterForModel("mooshroom").partFields());

        ModelSpider spiderModel = new ModelSpider();
        Map<String, ModelRenderer> spiderParts = CemAdapterRegistry.resolveParts(
                spiderModel, CemAdapterRegistry.adapterForModel("cave_spider"));
        assertEquals(spiderModel.spiderHead, spiderParts.get("head"));
        assertEquals(spiderModel.spiderLeg8, spiderParts.get("leg8"));

        ModelCow cowModel = new ModelCow();
        Map<String, ModelRenderer> cowParts = CemAdapterRegistry.resolveParts(
                cowModel, CemAdapterRegistry.adapterForModel("mooshroom"));
        assertEquals(cowModel.head, cowParts.get("head"));
        assertEquals(cowModel.leg4, cowParts.get("leg4"));
    }

    @Test
    void subclassKindResolvesExactClassFirstThenParent() {
        // Issue #2456: the exact kind wins over the superclass kind it used to inherit.
        assertEquals(List.of("cave_spider", "spider"),
                CemAdapterRegistry.modelNamesForClass(EntityCaveSpider.class));
        assertEquals(List.of("mooshroom", "cow"),
                CemAdapterRegistry.modelNamesForClass(EntityMooshroom.class));
        assertEquals(List.of("spider"),
                CemAdapterRegistry.modelNamesForClass(EntitySpider.class));
        assertEquals(List.of("cow"),
                CemAdapterRegistry.modelNamesForClass(EntityCow.class));
        assertTrue(CemAdapterRegistry.modelNamesForClass(Object.class).isEmpty());
        assertTrue(CemAdapterRegistry.modelNamesForEntity(null).isEmpty());
    }

    @Test
    void parentProgramRemainsTheFallbackForSubclassKinds() {
        // Issue #2456 fallback pin: own program wins; with none, the parent kind's
        // program still applies (the pre-registration inheritance behaviour).
        List<String> caveSpider = CemAdapterRegistry.modelNamesForClass(EntityCaveSpider.class);
        assertEquals("cave_spider", CemRenderRuntime.resolveModelName(caveSpider,
                Set.of("cave_spider", "spider")::contains));
        assertEquals("spider", CemRenderRuntime.resolveModelName(caveSpider,
                Set.of("spider")::contains));
        assertNull(CemRenderRuntime.resolveModelName(caveSpider, Set.of()::contains));

        List<String> mooshroom = CemAdapterRegistry.modelNamesForClass(EntityMooshroom.class);
        assertEquals("mooshroom", CemRenderRuntime.resolveModelName(mooshroom,
                Set.of("mooshroom", "cow")::contains));
        assertEquals("cow", CemRenderRuntime.resolveModelName(mooshroom,
                Set.of("cow")::contains));
        assertNull(CemRenderRuntime.resolveModelName(mooshroom, Set.of()::contains));
    }

    @Test
    void villagerPartsResolveAgainstVanillaModelFields() {
        // Issue #2619: every registered villager part id resolves to the vanilla
        // ModelVillager field it names, aliases included.
        ModelVillager model = new ModelVillager(0.0F, 0.0F, 0.0F);
        Map<String, ModelRenderer> parts = CemAdapterRegistry.resolveParts(
                model, CemAdapterRegistry.adapterForModel("villager"));
        assertEquals(model.villagerHead, parts.get("head"));
        assertEquals(model.villagerNose, parts.get("nose"));
        assertEquals(model.villagerBody, parts.get("body"));
        assertEquals(model.villagerRightArm, parts.get("arm_right"));
        assertEquals(model.villagerRightArm, parts.get("right_arm"));
        assertEquals(model.villagerLeftArm, parts.get("arm_left"));
        assertEquals(model.villagerLeftArm, parts.get("left_arm"));
        assertEquals(model.villagerRightLeg, parts.get("leg_right"));
        assertEquals(model.villagerRightLeg, parts.get("right_leg"));
        assertEquals(model.villagerLeftLeg, parts.get("leg_left"));
        assertEquals(model.villagerLeftLeg, parts.get("left_leg"));
        assertEquals(CemAdapterRegistry.adapterForModel("villager").partFields().size(),
                parts.size());
    }

    @Test
    void witchSharesVillagerTablePlusHatAndMole() {
        // Issue #2619: ModelWitch extends ModelVillager; the witch table is the
        // villager table plus hat/mole (private fields, so resolution through the
        // production reflective path is the pin).
        ModelWitch model = new ModelWitch(0.0F);
        Map<String, ModelRenderer> parts = CemAdapterRegistry.resolveParts(
                model, CemAdapterRegistry.adapterForModel("witch"));
        assertEquals(model.villagerHead, parts.get("head"));
        assertEquals(model.villagerNose, parts.get("nose"));
        assertEquals(model.villagerBody, parts.get("body"));
        assertEquals(model.villagerRightArm, parts.get("arm_right"));
        assertEquals(model.villagerLeftLeg, parts.get("leg_left"));
        assertNotNull(parts.get("hat"));
        assertNotNull(parts.get("mole"));
        assertEquals(CemAdapterRegistry.adapterForModel("witch").partFields().size(),
                parts.size());
        assertEquals(List.of("villager"),
                CemAdapterRegistry.modelNamesForClass(EntityVillager.class));
        assertEquals(List.of("witch"),
                CemAdapterRegistry.modelNamesForClass(EntityWitch.class));
    }
}
