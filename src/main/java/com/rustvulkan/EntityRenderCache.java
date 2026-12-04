/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.Map;

import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;

/**
 * {@code RenderManager.getEntityRenderObject} runs a {@code HashMap<Class,Render>}
 * lookup (plus the player-skin branch) several times per entity per pass. The
 * answer is stable per entity while the render map is unchanged, so this memoizes
 * it on the entity. The map is rebuilt each {@code renderEntities} pass —
 * bounding it to live entities — and {@code entityRenderMap.size()} is checked on
 * every hit so runtime registrations invalidate immediately.
 */
public final class EntityRenderCache {

    /** Entity -> renderer for the current frame. Entries carry the frame they were
     * stored in, so a new frame invalidates them without clearing (a fastutil clear
     * fills the whole table, every frame). Entities are dropped when they leave the
     * world ({@link #remove}) and everything on a world change ({@link #clear}); the
     * periodic sweep only backs up entities that left without the event. */
    private static final Reference2ObjectOpenHashMap<Entity, Slot> CACHE = new Reference2ObjectOpenHashMap<>(256);
    private static int mapSize = -1;
    private static int frame;

    private static final class Slot {
        Render<?> render;
        int frame;
    }

    private EntityRenderCache() {
    }

    /** {@code RenderGlobal.onEntityRemoved}: the entity left the client world (died,
     * despawned, unloaded) — drop its entry now instead of at the periodic sweep. */
    public static void remove(Entity entity) {
        CACHE.remove(entity);
    }

    /** World change or unload: nothing cached belongs to the new world. */
    public static void clear() {
        CACHE.clear();
    }

    public static void refresh(Map<Class<? extends Entity>, Render<? extends Entity>> entityRenderMap) {
        frame++;
        mapSize = entityRenderMap.size();
        if ((frame & 1023) == 0 || CACHE.size() > 4096) {
            CACHE.clear();
        }
    }

    @SuppressWarnings("unchecked")
    public static <T extends Entity> Render<T> get(Map<Class<? extends Entity>, Render<? extends Entity>> entityRenderMap,
            Entity entity) {
        Slot slot = CACHE.get(entity);
        if (slot != null && slot.frame == frame && entityRenderMap.size() == mapSize) {
            return (Render<T>) slot.render;
        }
        return null;
    }

    public static void put(Map<Class<? extends Entity>, Render<? extends Entity>> entityRenderMap, Entity entity,
            Render<?> render) {
        if (render != null && entityRenderMap.size() == mapSize) {
            Slot slot = CACHE.get(entity);
            if (slot == null) {
                slot = new Slot();
                CACHE.put(entity, slot);
            }
            slot.render = render;
            slot.frame = frame;
        }
    }
}
