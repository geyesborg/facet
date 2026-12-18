package org.soutalab.facet.forge.light;

import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ShaderFrameStateFeeder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Issue #1752 residual contract: the shader frame feeder's held-light values.
 * The feeder valued held stacks through the one-argument
 * {@link MinecraftDynamicLightService#stackLight(ItemStack)}, which reads
 * every stack under {@link DynamicLightPolicy#allEnabled()}, so a modpack
 * item override decided the dynamic light a held stack sheds but not the
 * {@code heldBlockLightValue} uniform the pack reads. These tests execute
 * the production {@link ShaderFrameStateFeeder#heldBlockLight} seat the
 * feeder now feeds through, and judge by the returned levels: under any
 * policy the feeder's value for a stack equals the gather path's value for
 * the same stack (a zombie holding it, valued by
 * {@link MinecraftDynamicLightService#lightLevel}), and differs from the
 * policy-free value exactly where an override speaks.
 */
class ShaderHeldLightPolicyContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static DynamicLightPolicy policy(String... itemOverrides) {
        return DynamicLightPolicy.of(true, true, true, true, true,
                List.of(itemOverrides), List.of());
    }

    /** The gather path's value for a stack: a zombie holding nothing but it. */
    private static int gatherHeldValue(ItemStack stack, DynamicLightPolicy policy) {
        EntityZombie holding = new EntityZombie(null);
        holding.setHeldItem(EnumHand.MAIN_HAND, stack.copy());
        return MinecraftDynamicLightService.lightLevel(holding, policy, null);
    }

    @Test
    void feederHeldLightEqualsGatherValueUnderEveryPolicy() {
        ItemStack[] stacks = {
                new ItemStack(Blocks.TORCH),
                new ItemStack(Items.LAVA_BUCKET),
                new ItemStack(Items.STICK),
                new ItemStack(Blocks.SEA_LANTERN, 1, 3),
                ItemStack.EMPTY,
        };
        DynamicLightPolicy[] policies = {
                DynamicLightPolicy.allEnabled(),
                policy("minecraft:torch=0"),
                policy("minecraft:stick=9"),
                policy("minecraft:lava_bucket=3", "minecraft:sea_lantern=0"),
        };
        for (DynamicLightPolicy policy : policies) {
            for (ItemStack stack : stacks) {
                assertEquals(gatherHeldValue(stack, policy),
                        ShaderFrameStateFeeder.heldBlockLight(stack, policy),
                        "the feeder and the gather must value " + stack + " alike");
            }
        }
    }

    @Test
    void levelZeroOverrideSuppressesTheFeederHeldLight() {
        ItemStack torch = new ItemStack(Blocks.TORCH);
        assertEquals(14, MinecraftDynamicLightService.stackLight(torch),
                "reference: with no policy a held torch reads its block light");
        assertEquals(0, ShaderFrameStateFeeder.heldBlockLight(torch, policy("minecraft:torch=0")),
                "a level-0 item override suppresses the feeder's held light like the gather's");
    }

    @Test
    void positiveOverrideLightsTheFeederHeldStack() {
        ItemStack stick = new ItemStack(Items.STICK);
        assertEquals(0, MinecraftDynamicLightService.stackLight(stick),
                "reference: with no policy a held stick gives no light");
        assertEquals(9, ShaderFrameStateFeeder.heldBlockLight(stick, policy("minecraft:stick=9")),
                "a positive item override lights the feeder's held stack like the gather's");
    }

    @Test
    void metaSpecificOverrideReachesTheFeederHeldLight() {
        ItemStack metaThree = new ItemStack(Items.STICK, 1, 3);
        ItemStack metaZero = new ItemStack(Items.STICK, 1, 0);
        DynamicLightPolicy policy = policy("minecraft:stick@3=7", "minecraft:stick=2");
        assertEquals(7, ShaderFrameStateFeeder.heldBlockLight(metaThree, policy),
                "the meta-specific override wins for the stack it names");
        assertEquals(2, ShaderFrameStateFeeder.heldBlockLight(metaZero, policy),
                "other metas fall back to the item-wide override");
    }

    @Test
    void noOverrideKeepsTheBuiltInFeederValues() {
        DynamicLightPolicy policy = DynamicLightPolicy.allEnabled();
        assertEquals(14, ShaderFrameStateFeeder.heldBlockLight(new ItemStack(Blocks.TORCH), policy));
        assertEquals(15, ShaderFrameStateFeeder.heldBlockLight(new ItemStack(Items.LAVA_BUCKET), policy));
        assertEquals(0, ShaderFrameStateFeeder.heldBlockLight(new ItemStack(Items.STICK), policy));
        assertEquals(0, ShaderFrameStateFeeder.heldBlockLight(ItemStack.EMPTY, policy));
    }
}
