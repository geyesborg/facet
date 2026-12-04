/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.EntityDataManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Entity flag reads ({@code isBurning}, {@code isInvisible}, health, child, wool...)
 * all go through {@code getEntry}: a read lock plus a boxed-{@code Integer} hash
 * lookup, several times per entity per rendered frame. Entries are only ever added,
 * by {@code setEntry} (via register) while the entity is built, and never replaced — so an array by
 * parameter id answers the same lookup without the lock. Misses (ids beyond the
 * array, entries registered some other way) take vanilla's path unchanged.
 */
@Mixin(EntityDataManager.class)
public abstract class EntityDataManagerMixin {

    @Unique
    private static final EntityDataManager.DataEntry<?>[] RV_NONE = new EntityDataManager.DataEntry<?>[0];
    /** Vanilla caps parameter ids at 254 per class hierarchy. */
    @Unique
    private static final int RV_MAX_ID = 256;

    @Unique
    private EntityDataManager.DataEntry<?>[] rv$byId = RV_NONE;

    @Redirect(method = "setEntry", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object rustvulkan$indexEntry(Map<Object, Object> entries, Object key, Object value) {
        if (key instanceof Integer id && value instanceof EntityDataManager.DataEntry<?> entry && id >= 0 && id < RV_MAX_ID) {
            EntityDataManager.DataEntry<?>[] byId = rv$byId;
            if (id >= byId.length) {
                byId = Arrays.copyOf(byId, Math.min(RV_MAX_ID, Math.max(id + 1, byId.length * 2)));
            }
            byId[id] = entry;
            rv$byId = byId;
        }
        return entries.put(key, value);
    }

    @Inject(method = "getEntry", at = @At("HEAD"), cancellable = true, require = 0)
    private <T> void rustvulkan$indexedEntry(DataParameter<T> key, CallbackInfoReturnable<EntityDataManager.DataEntry<T>> cir) {
        int id = key.getId();
        EntityDataManager.DataEntry<?>[] byId = rv$byId;
        if (id >= 0 && id < byId.length) {
            @SuppressWarnings("unchecked")
            EntityDataManager.DataEntry<T> entry = (EntityDataManager.DataEntry<T>) byId[id];
            if (entry != null) {
                cir.setReturnValue(entry);
            }
        }
    }

    /** Watcher writes carry entity state the repeat fingerprint can't
     * enumerate (custom names, flags, modded params). A real change forces one
     * full render — ItemStack/Optional containers are mutable, so they always
     * count. */
    @Inject(method = "set", at = @At("HEAD"), require = 0)
    private <T> void rustvulkan$watchSet(DataParameter<T> key, T value, CallbackInfo ci) {
        Entity owner = ((EntityDataManagerAccessor) this).rvEntity();
        if (value instanceof ItemStack || value instanceof java.util.Optional) {
            com.rustvulkan.EntityRepeat.dataDirty(owner);
            return;
        }
        T current = ((EntityDataManager) (Object) this).get(key);
        if (current == null || !current.equals(value)) {
            com.rustvulkan.EntityRepeat.dataDirty(owner);
        }
    }

    @Inject(method = "setEntryValues", at = @At("HEAD"), require = 0)
    private void rustvulkan$watchRead(List<EntityDataManager.DataEntry<?>> entries, CallbackInfo ci) {
        com.rustvulkan.EntityRepeat.dataDirty(((EntityDataManagerAccessor) this).rvEntity());
    }
}
