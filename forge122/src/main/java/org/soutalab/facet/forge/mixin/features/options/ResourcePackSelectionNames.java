package org.soutalab.facet.forge.mixin.features.options;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Canonicalises the pack names stored in {@code GameSettings.resourcePacks} /
 * {@code incompatibleResourcePacks} to the form vanilla 1.12.2 matches on.
 *
 * <p>Vanilla's selection seat is the {@code ResourcePackRepository} constructor:
 * for every string {@code s} in the settings list it scans the scanned entries
 * for {@code entry.getResourcePackName().equals(s)} - an exact match, nothing
 * else. An entry's name is {@code AbstractResourcePack.getPackName()}, the raw
 * file or folder name ({@code unicode-swap-test}, {@code pack.zip}), and the
 * vanilla GUI writes exactly that form back. Options files carried over from
 * 1.13+ (or written by external pack tools) instead store the {@code file/}
 * prefixed form ({@code file/unicode-swap-test}); on 1.12.2 such a selection
 * silently never matches any entry, so the pack is never applied and no warning
 * is logged (the "no longer compatible" warning only fires on a name match
 * that then fails the pack-format gate).
 *
 * <p>Stripping the {@code file/} prefix at settings load restores the match
 * for both folder and zip packs, and because {@code GameSettings.saveOptions}
 * writes the in-memory list back, the options file heals itself on the next
 * save. Names without the prefix pass through untouched; duplicates created
 * by the strip are collapsed, keeping first occurrence order.
 */
public final class ResourcePackSelectionNames {

    private static final String FILE_PREFIX = "file/";

    private ResourcePackSelectionNames() {
    }

    /** {@return the canonical 1.12.2 selection name for one stored name}. */
    public static String normalizeName(String name) {
        if (name != null && name.startsWith(FILE_PREFIX) && name.length() > FILE_PREFIX.length()) {
            return name.substring(FILE_PREFIX.length());
        }
        return name;
    }

    /** {@return a new list with every name canonicalised and duplicates collapsed}. */
    public static List<String> normalize(List<String> names) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (names != null) {
            for (String name : names) {
                String normalized = normalizeName(name);
                if (normalized != null) {
                    out.add(normalized);
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** Rewrites {@code names} in place to its canonical form. */
    public static void normalizeInPlace(List<String> names) {
        if (names == null) {
            return;
        }
        List<String> normalized = normalize(names);
        if (!normalized.equals(names)) {
            names.clear();
            names.addAll(normalized);
        }
    }
}
