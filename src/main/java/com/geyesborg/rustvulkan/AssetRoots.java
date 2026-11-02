/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.ResourcePackRepository;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;

/**
 * The jars and folders Rust reads blockstates, models and textures from, highest priority
 * first, mirroring how the resource manager layers them: enabled resource packs (the last in
 * the list wins), then mod sources (later mods win), then the vanilla client jar.
 */
final class AssetRoots {

    private static final String PROBE = "/assets/minecraft/blockstates/stone.json";

    private AssetRoots() { }

    static List<String> collect() {
        Set<String> roots = new LinkedHashSet<>();
        ResourcePackRepository packs = Minecraft.getMinecraft().getResourcePackRepository();
        List<ResourcePackRepository.Entry> enabled = new ArrayList<>(packs.getRepositoryEntries());
        for (int i = enabled.size() - 1; i >= 0; i--) {
            add(roots, new File(packs.getDirResourcepacks(), enabled.get(i).getResourcePackName()));
        }
        List<ModContainer> mods = new ArrayList<>(Loader.instance().getActiveModList());
        for (int i = mods.size() - 1; i >= 0; i--) {
            add(roots, mods.get(i).getSource());
        }
        File vanilla = vanillaRoot();
        if (vanilla != null) {
            add(roots, vanilla);
        } else {
            RustVulkanMod.LOGGER.warn("Could not locate the vanilla assets ({} not on the classpath)", PROBE);
        }
        return new ArrayList<>(roots);
    }

    private static void add(Set<String> roots, File file) {
        if (file != null && file.exists()) {
            roots.add(file.getAbsolutePath());
        }
    }

    /** The jar (or, in a dev environment, the folder) that holds the vanilla assets. */
    private static File vanillaRoot() {
        URL url = Minecraft.class.getResource(PROBE);
        if (url == null) {
            return null;
        }
        try {
            String spec = url.toString();
            if (spec.startsWith("jar:")) {
                return new File(URI.create(spec.substring(4, spec.indexOf("!/"))));
            }
            if (spec.startsWith("file:")) {
                File probe = new File(url.toURI());
                return probe.getParentFile().getParentFile().getParentFile().getParentFile();
            }
        } catch (URISyntaxException | IllegalArgumentException | IndexOutOfBoundsException e) {
            RustVulkanMod.LOGGER.warn("Could not resolve the vanilla assets from {}", url, e);
        }
        return null;
    }

}
