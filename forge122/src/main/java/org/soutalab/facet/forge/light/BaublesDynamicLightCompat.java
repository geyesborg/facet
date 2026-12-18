package org.soutalab.facet.forge.light;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

import java.lang.reflect.Method;

/**
 * Optional Baubles integration for the dynamic-light gather (issue #1752 group 2): a glowing
 * stack worn in a Baubles slot lights its wearer like a held stack does.
 * <p>
 * Baubles is not a Facet dependency, so its API is reached reflectively and resolved once.
 * The handler's own methods are looked up on the returned object rather than on a named
 * interface class, so the lookup does not depend on which package a given Baubles build
 * puts its handler interface in. The entry point itself comes in two shapes: the Bubbles
 * fork widens it to {@code getBaublesHandler(EntityLivingBase)}, while Azanor's Baubles
 * only declares {@code getBaublesHandler(EntityPlayer)} - both are accepted, in that
 * order, or Baubles-worn light silently stays 0 with the original mod installed.
 * When Baubles is absent - or anything in the chain refuses - the answer is 0 and the
 * gather simply sees no Baubles sources.
 */
final class BaublesDynamicLightCompat {

    /** Tri-state resolution: 0 = not tried yet, 1 = API resolved, -1 = absent or unusable. */
    private static int resolution;
    private static Method getBaublesHandler;
    private static Method getSlots;
    private static Method getStackInSlot;

    private BaublesDynamicLightCompat() {
    }

    /**
     * {@return the brightest stack light among the entity's Baubles slots, or 0 when none glow}.
     * Each worn stack is valued under the gather's {@code policy}, so a modpack item override
     * (issue #1752 group 3) decides a Baubles-worn stack exactly as it decides a held one.
     */
    static int baublesLight(EntityLivingBase living, DynamicLightPolicy policy) {
        if (!resolve()) {
            return 0;
        }
        // The EntityPlayer-shaped entry point (Azanor's Baubles) only accepts players;
        // anything else wearing nothing it can see answers 0 without invoking it.
        if (!getBaublesHandler.getParameterTypes()[0].isInstance(living)) {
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
                    level = Math.max(level, MinecraftDynamicLightService.stackLight((ItemStack) stack, policy));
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
            getBaublesHandler = lookupGetBaublesHandler(api);
            resolution = 1;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            resolution = -1;
        }
        return resolution > 0;
    }

    /**
     * Finds the API entry point in either shape it ships in: Bubbles'
     * {@code getBaublesHandler(EntityLivingBase)} first, then Azanor Baubles'
     * {@code getBaublesHandler(EntityPlayer)}. Package-private so the contract test can
     * pin both shapes - resolving only the widened one left Baubles-worn light at 0
     * whenever the original mod, not the fork, was installed.
     */
    static Method lookupGetBaublesHandler(Class<?> api) throws NoSuchMethodException {
        try {
            return api.getMethod("getBaublesHandler", EntityLivingBase.class);
        } catch (NoSuchMethodException widenedAbsent) {
            return api.getMethod("getBaublesHandler", EntityPlayer.class);
        }
    }
}
