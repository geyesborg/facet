package org.soutalab.facet.core.mcpatcher;

import java.util.List;

/**
 * Pure Random Entities texture resolver (MCPatcher primary profile).
 *
 * <p>Weighted selection maps the 32-bit entity seed deterministically into
 * the cumulative weight space via {@code target = Math.floorMod((long) seed, totalWeight)}
 * and selects the first slot {@code i} whose cumulative weight strictly
 * exceeds {@code target} (slots with weight {@code 0} are never picked;
 * missing trailing weights default to {@code 1}). This is the common
 * deterministic cumulative-weight form shared by MCPatcher's
 * {@code WeightedIndex.choose(skin)} and OptiFine's {@code id % sumAllWeights}
 * cumulative scan, while remaining non-negative for negative seeds.</p>
 */
public final class RandomEntityResolver {

    private RandomEntityResolver() {
    }

    /**
     * Resolves the texture path for an entity from its {@code entityId},
     * computing the seed via {@link RandomEntitySeed#fromEntityId(long)}.
     */
    public static String resolve(
            long entityId,
            String baseTexture,
            List<String> variants,
            MobRuleList rules,
            int origX,
            int origY,
            int origZ,
            String origBiome,
            boolean baby) {
        int seed = RandomEntitySeed.fromEntityId(entityId);
        return resolveWithSeed(seed, baseTexture, variants, rules, origX, origY, origZ, origBiome, baby);
    }

    /** Adult-state shorthand; {@code baby.N=true} entries never match through it. */
    public static String resolve(
            long entityId,
            String baseTexture,
            List<String> variants,
            MobRuleList rules,
            int origX,
            int origY,
            int origZ,
            String origBiome) {
        return resolve(entityId, baseTexture, variants, rules, origX, origY, origZ, origBiome, false);
    }

    /**
     * Resolves the texture path using a precomputed or persisted 32-bit seed.
     *
     * <p>{@code origX} and {@code origZ} are accepted for symmetry with the
     * entity's fixed spawn/first-seen coordinates; MCPatcher rules filter on
     * {@code origY} and {@code origBiome}. {@code baby} is the entity's live
     * child state, not first-seen: a baby grows up, so callers must
     * re-resolve (and drop any cached answer) when it flips.</p>
     */
    public static String resolveWithSeed(
            int seed,
            String baseTexture,
            List<String> variants,
            MobRuleList rules,
            int origX,
            int origY,
            int origZ,
            String origBiome,
            boolean baby) {
        if (variants == null || variants.isEmpty()) {
            return baseTexture;
        }
        if (rules == null || rules.isEmpty()) {
            int index = Math.floorMod(seed, variants.size());
            return variants.get(index);
        }
        for (MobRuleList.Entry entry : rules.entries()) {
            if (!entry.matches(origBiome, origY, baby)) {
                continue;
            }
            int skinNumber = pickSkin(seed, entry, variants.size());
            if (skinNumber < 0) {
                // All effective weights are zero: this entry selects
                // nothing, so the next matching entry decides.
                continue;
            }
            int variantIndex = skinNumber - 1;
            if (variantIndex >= 0 && variantIndex < variants.size()) {
                return variants.get(variantIndex);
            }
            return baseTexture;
        }
        return baseTexture;
    }

    /** Adult-state shorthand; {@code baby.N=true} entries never match through it. */
    public static String resolveWithSeed(
            int seed,
            String baseTexture,
            List<String> variants,
            MobRuleList rules,
            int origX,
            int origY,
            int origZ,
            String origBiome) {
        return resolveWithSeed(seed, baseTexture, variants, rules, origX, origY, origZ, origBiome, false);
    }

    /** Returns the 1-based skin number, or -1 when the entry selects nothing. */
    private static int pickSkin(int seed, MobRuleList.Entry entry, int variantCount) {
        int count = entry.allSkins() ? variantCount : entry.skins().size();
        if (count <= 0) {
            return -1;
        }
        int slot = pickWeightedSlot(seed, count, entry.weights());
        if (slot < 0) {
            return -1;
        }
        return entry.allSkins() ? (slot + 1) : entry.skins().get(slot);
    }

    /**
     * Deterministic cumulative-weight selection:
     * {@code target = Math.floorMod((long) seed, totalWeight)}, returning
     * the first index {@code i} with {@code target < sum_{k=0..i} weight[k]}.
     * Missing weights default to {@code 1}; returns {@code -1} if total weight
     * is non-positive.
     */
    static int pickWeightedSlot(int seed, int count, List<Integer> weights) {
        if (count <= 0) {
            return -1;
        }
        if (weights == null || weights.isEmpty()) {
            return Math.floorMod(seed, count);
        }
        long totalWeight = 0L;
        for (int i = 0; i < count; i++) {
            int w = i < weights.size() ? Math.max(0, weights.get(i)) : 1;
            totalWeight += w;
        }
        if (totalWeight <= 0L) {
            return -1;
        }
        long target = Math.floorMod((long) seed, totalWeight);
        long cumulative = 0L;
        for (int i = 0; i < count; i++) {
            int w = i < weights.size() ? Math.max(0, weights.get(i)) : 1;
            cumulative += w;
            if (target < cumulative) {
                return i;
            }
        }
        return count - 1;
    }
}
