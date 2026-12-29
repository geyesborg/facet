/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.shader.uniforms.PackStateBucket;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-program state-bucket variant table for pack fragment modules
 * (SPEC-CONST-SCOPE-2026-12-06 seat 1, q-facet-v040-0460): each registered
 * program keeps its base (unfolded) fragment words and its lowered source;
 * the variant for a {@link PackStateBucket} is produced lazily by folding
 * exactly the fields that are zero in that bucket
 * ({@link PackStateBucket#zeroFoldFields}) with
 * {@link SpirvStateFoldPass}, and cached for the pack's lifetime.
 *
 * <p>Value-exactness contract: a variant for bucket B may only be bound on
 * frames whose {@link PackStateBucket#of} equals B. On such frames every
 * folded field carries exactly zero in the live uniform block, so the
 * variant computes bit-identical output to the base module (the fold only
 * rewrites loads of those fields to the zero constant of the same type).
 *
 * <p>The base module stays the fallback for every bucket: a program whose
 * lowered source carries no foldable block, or a bucket never requested,
 * costs nothing. Variant production is a pure word transform over the
 * already-compiled base words - no GLSL recompile - so a bucket transition
 * never stalls on shaderc; the executor may bind the base module until the
 * requested variant is present.
 *
 * <p>Each distinct folded-words array of a program also carries a small
 * ordinal (base words are ordinal 0): two buckets whose folds are
 * content-equal share one ordinal and one canonical array, so pipeline
 * identity can follow the folded variant instead of the bucket number
 * (#4614). This slice is the machinery only - no creation seat reads the
 * ordinal yet, so pipeline keys are unchanged until the wiring slice.
 */
public final class PackStateVariants {

    private record BaseModule(int[] fragWords, String loweredFragment) {
    }

    /**
     * One resolved variant: the canonical fragment words for a bucket and
     * the ordinal of that distinct words array within its program. Equal
     * ordinals mean content-equal words; different ordinals mean the words
     * differ. Ordinals are only comparable within one program and one
     * registration - re-registering a program restarts them from its new
     * base.
     */
    public record Variant(int[] words, int ordinal) {
    }

    private final Map<String, BaseModule> baseModules = new ConcurrentHashMap<>();
    private final Map<String, Map<Integer, Variant>> variants = new ConcurrentHashMap<>();
    // Per program, the canonical distinct words arrays by ordinal; index 0
    // is always the registered base. Guarded by synchronizing on the list
    // itself, and only ever touched on materialization - never on a hit.
    private final Map<String, List<int[]>> distinctVariants = new ConcurrentHashMap<>();

    /** Registers one program's base fragment module and its lowered source. */
    public void register(String programName, int[] baseFragWords, String loweredFragment) {
        if (programName == null || baseFragWords == null) {
            return;
        }
        baseModules.put(programName, new BaseModule(baseFragWords, loweredFragment));
        // Re-registration replaces the base (the half-res recompile seat
        // re-registers its pass key and the later registration must win),
        // so variants folded from the previous base are stale: drop the
        // key's cached variants with it and let the next ask refold from
        // the new base. The distinct-variant table drops in the same call,
        // reseeded with the new base at ordinal 0, or ordinal meanings
        // would point at the previous base's arrays. Other keys' variants
        // and ordinals are untouched.
        variants.remove(programName);
        List<int[]> distinct = new ArrayList<>();
        distinct.add(baseFragWords);
        distinctVariants.put(programName, distinct);
    }

    public boolean isRegistered(String programName) {
        return baseModules.containsKey(programName);
    }

    /**
     * The fragment words of {@code programName} specialized for
     * {@code bucket}: the base words when the program is unregistered or
     * its lowered source carries no foldable member for the bucket, else
     * the (cached) folded variant. Never returns {@code null} for a
     * registered program.
     */
    public int[] wordsFor(String programName, int bucket) {
        Variant variant = resolve(programName, bucket);
        return variant == null ? null : variant.words();
    }

    /**
     * The {@link Variant} of {@code programName} for {@code bucket} - words
     * and ordinal from the same resolution, so a caller keying a pipeline
     * on the ordinal can never pair it with another bucket's words.
     * {@code null} for an unregistered program, exactly as
     * {@link #wordsFor}; a blockless or zero-fold program resolves to
     * ordinal 0 with its base words by identity.
     */
    public Variant resolve(String programName, int bucket) {
        BaseModule base = baseModules.get(programName);
        if (base == null) {
            return null;
        }
        // Probe both tables get-first: computeIfAbsent synchronizes on the
        // bin head even when the entry is already present, and the inner
        // lambda captures base, so it allocated on every ask. The steady
        // state is a hit at both levels - a program's variant for the
        // current bucket was folded on an earlier pipeline resolution - so
        // it now costs two plain gets returning the stored entry.
        // computeIfAbsent stays for a first sight at either level, so racing
        // first sights still meet there and fold at most once per
        // (program, bucket); the content dedupe that assigns the ordinal
        // runs only inside that materialization, never on a hit.
        Map<Integer, Variant> byBucket = variants.get(programName);
        if (byBucket != null) {
            Variant cached = byBucket.get(bucket);
            if (cached != null) {
                return cached;
            }
        }
        return variants.computeIfAbsent(programName, name -> new ConcurrentHashMap<>())
                .computeIfAbsent(bucket, b -> materialize(programName, base, b));
    }

    private Variant materialize(String programName, BaseModule base, int bucket) {
        int[] folded = fold(base, bucket);
        // Content dedupe against the program's distinct arrays: a bucket
        // whose fold is content-equal to an earlier one (the program loads
        // none of the fields that changed between them) shares that
        // ordinal and canonical array instead of minting a new identity
        // for identical shader words. Synchronization covers only this
        // assignment; hits never reach here.
        List<int[]> distinct = distinctVariants.computeIfAbsent(programName, name -> {
            List<int[]> seeded = new ArrayList<>();
            seeded.add(base.fragWords());
            return seeded;
        });
        synchronized (distinct) {
            for (int ordinal = 0; ordinal < distinct.size(); ordinal++) {
                if (Arrays.equals(distinct.get(ordinal), folded)) {
                    return new Variant(distinct.get(ordinal), ordinal);
                }
            }
            distinct.add(folded);
            return new Variant(folded, distinct.size() - 1);
        }
    }

    private static int[] fold(BaseModule base, int bucket) {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                base.loweredFragment(), PackStateBucket.zeroFoldFields(bucket));
        if (target == null) {
            return base.fragWords();
        }
        return SpirvStateFoldPass.fold(base.fragWords(), target.binding(), target.memberIndices())
                .words();
    }

    /** Number of materialized (program, bucket) variants; diagnostics and tests. */
    public int variantCount() {
        int count = 0;
        for (Map<Integer, Variant> byBucket : variants.values()) {
            count += byBucket.size();
        }
        return count;
    }

    /**
     * Number of distinct folded-words arrays (ordinals) materialized for
     * {@code programName}, counting the base at ordinal 0 once registered;
     * 0 for an unregistered program. Diagnostics and tests.
     */
    public int distinctVariantCount(String programName) {
        List<int[]> distinct = distinctVariants.get(programName);
        if (distinct == null) {
            return 0;
        }
        synchronized (distinct) {
            return distinct.size();
        }
    }
}
