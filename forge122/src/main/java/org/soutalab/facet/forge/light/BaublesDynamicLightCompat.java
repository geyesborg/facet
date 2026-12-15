package org.soutalab.facet.forge.light;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;

import java.lang.reflect.Method;

/**
 * Optional Baubles integration for the dynamic-light gather (issue #1752 group 2): a glowing
 * stack worn in a Baubles slot lights its wearer like a held stack does.
 * <p>
 * Baubles is not a Facet dependency, so its API is reached reflectively and resolved once.
 * The handler's own methods are looked up on the returned object rather than on a named
 * interface class, so the lookup does not depend on which package a given Baubles build
 * puts its handler interface in. When Baubles is absent - or anything in the chain refuses -
 * the answer is 0 and the gather simply sees no Baubles sources.
 */
final class BaublesDynamicLightCompat {

    /** Tri-state resolution: 0 = not tried yet, 1 = API resolved, -1 = absent or unusable. */
    private static int resolution;
    private static Method getBaublesHandler;
    private static Method getSlots;
    private static Method getStackInSlot;

    private BaublesDynamicLightCompat() {
    }

    /** {@return the brightest stack light among the entity's Baubles slots, or 0 when none glow}. */
    static int baublesLight(EntityLivingBase living) {
        if (!resolve()) {
            return 0;
        }
        try {
            Object handler = getBaublesHandler.invoke(null, living);
            if (handler == null) {
                return 0;
            }
            if (getSlots == null) {
                Class<?> handlerClass = handler.getClass();
                getSlots = handlerClass.getMethod("getSlots");
                getStackInSlot = handlerClass.getMethod("getStackInSlot", int.class);
            }
            int slots = (Integer) getSlots.invoke(handler);
            int level = 0;
            for (int slot = 0; slot < slots; slot++) {
                Object stack = getStackInSlot.invoke(handler, slot);
                if (stack instanceof ItemStack) {
                    level = Math.max(level, MinecraftDynamicLightService.stackLight((ItemStack) stack));
                }
            }
            return level;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // A Baubles build whose handler does not match the expected shape contributes
            // nothing; it must never break the gather.
            return 0;
        }
    }

    private static boolean resolve() {
        if (resolution != 0) {
            return resolution > 0;
        }
        try {
            Class<?> api = Class.forName("baubles.api.BaublesApi");
            getBaublesHandler = api.getMethod("getBaublesHandler", EntityLivingBase.class);
            resolution = 1;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            resolution = -1;
        }
        return resolution > 0;
    }
}
