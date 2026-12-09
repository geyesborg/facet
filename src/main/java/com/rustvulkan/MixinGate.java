/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Applies none of the mod's mixins when the renderer is disabled, so a
 * disabled run is the unmodified game: the reference to compare against.
 * Disabled means {@code -Drustvulkan.disable=true} or a file named
 * {@code rustvulkan-disable} in the game directory. Before this the hooks
 * stayed in and kept cancelling parts of vanilla's drawing (no HUD, no End
 * sky), which made the "vanilla" run useless as a reference.
 */
public final class MixinGate implements IMixinConfigPlugin {
    private static final boolean DISABLED = Boolean.getBoolean("rustvulkan.disable")
            || new java.io.File("rustvulkan-disable").exists();

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return !DISABLED;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
