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

    /**
     * Everything one registration owns: its base, the variants folded from
     * that base, and the distinct-words table their ordinals index into.
     * The three are published together, in one map put, because they are
     * only meaningful together: publishing them in separate maps let a
     * resolve that had read the old base materialize its variant into the
     * new registration's tables after a re-register landed between the
     * read and the materialization, caching old-base words (at ordinal 1
     * of the new distinct table) as the new base's variant for good.
     */
    private static final class ProgramState {
        final BaseModule base;
        final Map<Integer, Variant> variants = new ConcurrentHashMap<>();
        // The canonical distinct words arrays by ordinal; index 0 is always
        // this registration's base. Guarded by synchronizing on the list
        // itself, and only ever touched on materialization - never on a hit.
        final List<int[]> distinct = new ArrayList<>();

        ProgramState(BaseModule base) {
            this.base = base;
            this.distinct.add(base.fragWords());
        }
    }

    private final Map<String, ProgramState> programs = new ConcurrentHashMap<>();

    /** Registers one program's base fragment module and its lowered source. */
    public void register(String programName, int[] baseFragWords, String loweredFragment) {
        if (programName == null || baseFragWords == null) {
            return;
        }
        // Re-registration replaces the base (the half-res recompile seat
        // re-registers its pass key and the later registration must win),
        // so variants folded from the previous base are stale. The whole
        // registration - base, variant cache and distinct table reseeded
        // with the new base at ordinal 0 - is swapped in one put: a resolve
        // racing the swap either sees the old registration whole (and any
        // variant it materializes lands in that now-unreachable state,
        // never in the new tables) or the new one whole. Other keys'
        // variants and ordinals are untouched.
        programs.put(programName, new ProgramState(new BaseModule(baseFragWords, loweredFragment)));
    }

    public boolean isRegistered(String programName) {
        return programs.containsKey(programName);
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
        // One get takes the registration whole: base, cache and distinct
        // table below all belong to the same registration even if a
        // re-register lands while this resolve materializes.
        ProgramState state = programs.get(programName);
        if (state == null) {
            return null;
        }
        // Probe get-first: computeIfAbsent synchronizes on the bin head
        // even when the entry is already present, and its lambda captures
        // state, so it would allocate on every ask. The steady state is a
        // hit - a program's variant for the current bucket was folded on an
        // earlier pipeline resolution - so it costs two plain gets.
        // computeIfAbsent stays for a first sight, so racing first sights
        // still meet there and fold at most once per (program, bucket);
        // the content dedupe that assigns the ordinal runs only inside
        // that materialization, never on a hit.
        Variant cached = state.variants.get(bucket);
        if (cached != null) {
            return cached;
        }
        return state.variants.computeIfAbsent(bucket, b -> materialize(state, b));
    }

    private Variant materialize(ProgramState state, int bucket) {
        int[] folded = fold(state.base, bucket);
        // Content dedupe against this registration's distinct arrays: a
        // bucket whose fold is content-equal to an earlier one (the program
        // loads none of the fields that changed between them) shares that
        // ordinal and canonical array instead of minting a new identity
        // for identical shader words. Synchronization covers only this
        // assignment; hits never reach here.
        synchronized (state.distinct) {
            for (int ordinal = 0; ordinal < state.distinct.size(); ordinal++) {
                if (Arrays.equals(state.distinct.get(ordinal), folded)) {
                    return new Variant(state.distinct.get(ordinal), ordinal);
                }
            }
            state.distinct.add(folded);
            return new Variant(folded, state.distinct.size() - 1);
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
        for (ProgramState state : programs.values()) {
            count += state.variants.size();
        }
        return count;
    }

    /**
     * Number of distinct folded-words arrays (ordinals) materialized for
     * {@code programName}, counting the base at ordinal 0 once registered;
     * 0 for an unregistered program. Diagnostics and tests.
     */
    public int distinctVariantCount(String programName) {
        ProgramState state = programs.get(programName);
        if (state == null) {
            return 0;
        }
        synchronized (state.distinct) {
            return state.distinct.size();
        }
    }
}
