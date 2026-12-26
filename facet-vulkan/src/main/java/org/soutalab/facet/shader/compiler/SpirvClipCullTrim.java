/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.soutalab.facet.core.shader.SpirvModuleBundle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The compiler-seat trim the generation gate's design reserved as its follow-up
 * slice (PACK-GENERATION-CRASH-FIX-2026-11-29 section 2): when a compiled pack
 * module declares ClipDistance / CullDistance arrays larger than the device
 * limits the generation gate enforces, the declaration - never the behaviour -
 * may be rewritten smaller, but only under a proof.
 *
 * <p>The situation this answers (PACK-CONFIRM4-LEG-VERDICTS-2026-11-29): both
 * yardstick packs' first non-terrain shadow programs declare clip 8 + cull 1
 * against a combined device limit of 8, so the gate refuses generation and the
 * pack state machine ends FAILED - the processes live, but no pack frame ever
 * presents. The declaration is the gl_PerVertex block form glslang emits; what
 * the shader actually touches is usually far smaller.
 *
 * <p>The proof, per built-in, over the whole module: every access to the
 * built-in's array goes through an access chain (or a literal composite
 * extract / insert) whose element index is a constant, and the largest such
 * index bounds the needed size. The classification is by type, not by
 * dataflow: every id whose type is a pointer to the built-in's array type -
 * variable, chain result, function parameter, phi alike - must be used only in
 * the allowed shapes, and the same holds for pointers to / values of the
 * enclosing block and for values of the array itself. Anything else - a
 * dynamic index, a whole-array or whole-block load / store / copy, pointer
 * arithmetic anywhere in the module, an unresolvable (specialisation) array
 * length, a use this walk does not recognise - fails the proof for that
 * built-in, and an unproven declaration is never trimmed: the gate keeps
 * refusing it and the pack fails as it does today, which is the correct
 * resting place for a declaration whose use cannot be bounded.
 *
 * <p>The rewrite itself is minimal: each trimmed array type is repointed at a
 * fresh {@code OpConstant} carrying the smaller length (the original constant
 * may be shared with unrelated arrays and is never edited), inserted beside
 * the original in the constant section, with the header bound raised to
 * match. Nothing else in the module changes - no instruction, decoration or
 * capability is touched - so the trimmed module is the same program with a
 * declaration that states the size the proof established. A stage is trimmed
 * only when the whole bundle's post-trim declaration fits the limits the gate
 * composes (the largest vertex / geometry declaration against each limit and
 * the combined one); a trim that would still fail the gate is not applied.
 * The per-built-in target is the largest proven need across the bundle's
 * stages, so stages that declare the built-in keep one size.
 *
 * <p>One declaration shape the shrink cannot help is a built-in that is
 * declared but never accessed at all: its floor is 1, not 0, because an array
 * type has no zero length. That shape is not hypothetical - glslang emits a
 * placeholder {@code CullDistance[1]} member into every gl_PerVertex block
 * whether or not the shader names it (measured over the pack-confirm5
 * spirv-cache: every vertex module carries it, no module accesses it), so a
 * shadow program that writes all 8 clip planes reads as 8 + 1 = 9 against a
 * combined limit of 8 even though the cull declaration is pure overhead. For
 * that shape - and only that shape - the declaration may be removed outright:
 * the proof must hold with a needed size of exactly 0, every declaration site
 * must be the struct-member form, and the members the removal takes out of
 * any one struct must form that struct's tail, so no surviving member's index
 * moves and no access chain, composite extract or decoration of a surviving
 * member changes meaning. The removal drops the member from its
 * {@code OpTypeStruct} together with its {@code OpMemberDecorate} /
 * {@code OpMemberName}; the capability stays (a declared-but-unused
 * capability is valid, and the feature gate reads it separately from the
 * sizes). The standalone variable form is never removed - it keeps the
 * shrink floor of 1 - and a built-in declared in the member form in one
 * stage but the variable form in another stays in every stage: elimination,
 * like the trim target, is a bundle-wide decision or it does not happen.
 *
 * <p>The limits trim above cannot help a device that lacks the feature itself:
 * a module declaring the ClipDistance capability is uncreatable on a device
 * created without {@code shaderClipDistance}, however small the declaration
 * (the VUID 08740 shape the factory gate refuses). For that shape
 * {@link #dropDeclarationsForDisabledFeatures} removes the declaration
 * outright - the same elimination proof (needed size exactly 0, member form,
 * struct tail), extended to the {@code OpCapability} the limits case keeps:
 * here the capability is itself the illegality, so it goes with the member.
 * A built-in that is actually accessed, or whose declaration the proof cannot
 * clear, is never dropped: the gate keeps refusing it, which is the correct
 * resting place for a program that genuinely clips on a device that cannot.
 * Measured seat: the Xiaomi 11T's Mali-G77 reports no native clip distances
 * (GLSM reads the same answer: "native clip distances: 0"), and BSL's shadow
 * program carries a glslang-emitted ClipDistance[1] member it never accesses,
 * so every pack frame failed the gate (FIX-ANDROID-TERRAIN7-2026-12-03).
 *
 * <p>Pure functions of the word arrays; no device access - the limits arrive
 * as parameters, exactly as they do at the gate.
 */
public final class SpirvClipCullTrim {

    private SpirvClipCullTrim() {
    }

    // Opcodes (SPIR-V specification numbering; the reflection reader in
    // org.soutalab.facet.vulkan.pack.SpirvReflection pins the shared subset).
    private static final int OP_UNDEF = 1;
    private static final int OP_MEMBER_NAME = 6;
    private static final int OP_LINE = 8;
    private static final int OP_TYPE_INT = 21;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_ARRAY = 28;
    private static final int OP_TYPE_RUNTIME_ARRAY = 29;
    private static final int OP_TYPE_STRUCT = 30;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_CONSTANT = 43;
    private static final int OP_CONSTANT_COMPOSITE = 44;
    private static final int OP_SPEC_CONSTANT = 50;
    private static final int OP_SPEC_CONSTANT_COMPOSITE = 51;
    private static final int OP_FUNCTION = 54;
    private static final int OP_FUNCTION_PARAMETER = 55;
    private static final int OP_FUNCTION_END = 56;
    private static final int OP_FUNCTION_CALL = 57;
    private static final int OP_VARIABLE = 59;
    private static final int OP_LOAD = 61;
    private static final int OP_STORE = 62;
    private static final int OP_COPY_MEMORY = 63;
    private static final int OP_COPY_MEMORY_SIZED = 64;
    private static final int OP_ACCESS_CHAIN = 65;
    private static final int OP_IN_BOUNDS_ACCESS_CHAIN = 66;
    private static final int OP_PTR_ACCESS_CHAIN = 67;
    private static final int OP_COMPOSITE_CONSTRUCT = 80;
    private static final int OP_COMPOSITE_EXTRACT = 81;
    private static final int OP_COMPOSITE_INSERT = 82;
    private static final int OP_COPY_OBJECT = 83;
    private static final int OP_IN_BOUNDS_PTR_ACCESS_CHAIN = 70;
    private static final int OP_DECORATE = 71;
    private static final int OP_MEMBER_DECORATE = 72;
    private static final int OP_SELECT = 169;
    private static final int OP_VECTOR_SHUFFLE = 79;
    private static final int OP_PHI = 245;
    private static final int OP_RETURN = 253;
    private static final int OP_RETURN_VALUE = 254;

    private static final int OP_CAPABILITY = 17;

    private static final int DECORATION_BUILT_IN = 11;
    private static final int BUILT_IN_CLIP_DISTANCE = 3;
    private static final int BUILT_IN_CULL_DISTANCE = 4;
    // The capability ids, pinned to the same values SpirvReflection reads
    // (CAPABILITY_CLIP_DISTANCE / CAPABILITY_CULL_DISTANCE there).
    private static final int CAPABILITY_CLIP_DISTANCE = 32;
    private static final int CAPABILITY_CULL_DISTANCE = 33;

    /**
     * One module's clip/cull shape as this walk reads it: the declared sizes
     * (the largest declaration per built-in, the same doctrine the gate's
     * reflection applies), the proven needed sizes (the largest constant
     * element index used, plus one; 0 when the built-in is declared but never
     * accessed), whether the proof held, and whether the declaration may be
     * removed outright (the proof held with a needed size of 0 and every
     * site is a removable struct-member tail). A needed size is meaningful
     * only when the matching {@code provable} flag is set.
     */
    public record ModuleShape(int clipDeclared, int cullDeclared,
                              int clipNeeded, int cullNeeded,
                              boolean clipProvable, boolean cullProvable,
                              boolean clipEliminable, boolean cullEliminable) {
    }

    /** {@return the module's clip/cull shape} - declared sizes and the proof outcome. */
    public static ModuleShape analyze(int[] words) {
        ModuleAnalysis analysis = analyzeModule(words);
        return new ModuleShape(
                analysis.clip.declared, analysis.cull.declared,
                analysis.clip.needed, analysis.cull.needed,
                analysis.clip.provable, analysis.cull.provable,
                analysis.clip.eliminable, analysis.cull.eliminable);
    }

    /**
     * Trims one module against the given limits: {@return the trimmed words},
     * or the input array itself when the declaration already fits, when the
     * proof fails for a built-in that would have to shrink, or when even the
     * proven sizes do not fit - in every such case the module is left exactly
     * as compiled and the generation gate's verdict on it stands.
     */
    public static int[] trimModule(int[] words,
            int maxClipDistances, int maxCullDistances, int maxCombinedClipAndCullDistances) {
        if (!limitsUsable(maxClipDistances, maxCullDistances, maxCombinedClipAndCullDistances)) {
            return words;
        }
        ModuleAnalysis analysis = analyzeModule(words);
        int clipTarget = target(analysis.clip);
        int cullTarget = target(analysis.cull);
        int postClip = analysis.clip.eliminable ? 0 : postDeclared(analysis.clip, clipTarget);
        int postCull = analysis.cull.eliminable ? 0 : postDeclared(analysis.cull, cullTarget);
        if (!fits(postClip, postCull,
                maxClipDistances, maxCullDistances, maxCombinedClipAndCullDistances)) {
            return words;
        }
        if (postClip == analysis.clip.declared && postCull == analysis.cull.declared) {
            return words;
        }
        int[] out = words;
        if (analysis.clip.eliminable || analysis.cull.eliminable) {
            out = eliminate(out, analysis, true, true);
        }
        if (clipTarget >= 0 || cullTarget >= 0) {
            // After an elimination the surviving built-in's sites are
            // unchanged, but the rewrite reads instruction positions from
            // the analysis, so it is re-run over the new words.
            ModuleAnalysis fresh = out == words ? analysis : analyzeModule(out);
            out = rewrite(out, fresh, target(fresh.clip), target(fresh.cull));
        }
        return out;
    }

    /**
     * Trims a compiled program's bundle: the per-built-in target is the
     * largest proven need across the stages that declare it (a built-in one
     * stage cannot prove stays untrimmed in every stage), and the fit is
     * judged on the composition the generation gate applies - the largest
     * vertex / geometry declaration per built-in against the limits. The
     * fragment stage's own declarations do not enter that composition, but a
     * fragment proof failure still blocks the trim: its reads index the same
     * interface the vertex stage would shrink.
     *
     * @return a bundle with trimmed stage words, or the input bundle when no
     * trim applies
     */
    public static SpirvModuleBundle trim(SpirvModuleBundle bundle,
            int maxClipDistances, int maxCullDistances, int maxCombinedClipAndCullDistances) {
        if (!limitsUsable(maxClipDistances, maxCullDistances, maxCombinedClipAndCullDistances)) {
            return bundle;
        }
        int[][] stages = {bundle.vertexWords(), bundle.fragmentWords(), bundle.geometryWords()};
        ModuleAnalysis[] analyses = new ModuleAnalysis[stages.length];
        for (int s = 0; s < stages.length; s++) {
            if (stages[s] != null) {
                analyses[s] = analyzeModule(stages[s]);
            }
        }
        boolean clipEliminable = bundleEliminable(analyses, true);
        boolean cullEliminable = bundleEliminable(analyses, false);
        int clipTarget = clipEliminable ? -1 : bundleTarget(analyses, true);
        int cullTarget = cullEliminable ? -1 : bundleTarget(analyses, false);
        int postClip = 0;
        int postCull = 0;
        int declaredClip = 0;
        int declaredCull = 0;
        // The gate composes vertex + geometry only (stage indices 0 and 2).
        for (int s : new int[]{0, 2}) {
            if (analyses[s] == null) {
                continue;
            }
            postClip = Math.max(postClip,
                    clipEliminable ? 0 : postDeclared(analyses[s].clip, clipTarget));
            postCull = Math.max(postCull,
                    cullEliminable ? 0 : postDeclared(analyses[s].cull, cullTarget));
            declaredClip = Math.max(declaredClip, analyses[s].clip.declared);
            declaredCull = Math.max(declaredCull, analyses[s].cull.declared);
        }
        if (!fits(postClip, postCull,
                maxClipDistances, maxCullDistances, maxCombinedClipAndCullDistances)) {
            return bundle;
        }
        if (postClip == declaredClip && postCull == declaredCull) {
            return bundle;
        }
        int[][] trimmed = new int[stages.length][];
        boolean changed = false;
        for (int s = 0; s < stages.length; s++) {
            if (stages[s] == null) {
                continue;
            }
            int[] stageWords = stages[s];
            ModuleAnalysis stageAnalysis = analyses[s];
            if ((clipEliminable && stageAnalysis.clip.eliminable)
                    || (cullEliminable && stageAnalysis.cull.eliminable)) {
                stageWords = eliminate(stageWords, stageAnalysis,
                        clipEliminable, cullEliminable);
                stageAnalysis = analyzeModule(stageWords);
            }
            trimmed[s] = rewrite(stageWords, stageAnalysis, clipTarget, cullTarget);
            changed |= trimmed[s] != stages[s];
        }
        if (!changed) {
            return bundle;
        }
        return new SpirvModuleBundle(
                trimmed[0], trimmed[1], stages[2] == null ? null : trimmed[2]);
    }

    /**
     * Drops the clip/cull declarations a disabled device feature cannot serve:
     * for each built-in whose feature is disabled, when the bundle-wide proof
     * clears the declaration for removal (proven needed size 0 and the
     * struct-member form, under the tail verdict matching the removal set -
     * the joint verdict when both built-ins go, the alone verdict when only
     * one does, since removing a member in front of a surviving one would
     * renumber it), the member is eliminated in every declaring stage and the
     * {@code OpCapability} is removed from every stage. A stage that declares
     * only the bare capability, with no built-in declaration at all, has that
     * capability removed as well: nothing references a capability. A built-in
     * any stage actually accesses, or declares in a form the proof cannot
     * clear, keeps its declaration and its capability, and the generation
     * gate's refusal stands for it.
     *
     * @return a bundle with the unsupported declarations dropped, or the input
     * bundle when both features are enabled or no drop is proven
     */
    public static SpirvModuleBundle dropDeclarationsForDisabledFeatures(SpirvModuleBundle bundle,
            boolean clipDistanceEnabled, boolean cullDistanceEnabled) {
        if (clipDistanceEnabled && cullDistanceEnabled) {
            return bundle;
        }
        int[][] stages = {bundle.vertexWords(), bundle.fragmentWords(), bundle.geometryWords()};
        ModuleAnalysis[] analyses = new ModuleAnalysis[stages.length];
        for (int s = 0; s < stages.length; s++) {
            if (stages[s] != null) {
                analyses[s] = analyzeModule(stages[s]);
            }
        }
        boolean both = !clipDistanceEnabled && !cullDistanceEnabled;
        boolean dropClip = !clipDistanceEnabled && droppable(analyses, true, both);
        boolean dropCull = !cullDistanceEnabled && droppable(analyses, false, both);
        if (both && dropClip != dropCull) {
            // The joint tail verdict was settled over the two built-ins'
            // members together; when only one of them clears it, that one
            // may still go alone if its own tail verdict clears it in every
            // declaring stage, and the other then stays as compiled.
            if (!dropClip) {
                dropClip = droppable(analyses, true, false);
            }
            if (!dropCull) {
                dropCull = droppable(analyses, false, false);
            }
        }
        if (!dropClip && !dropCull) {
            return bundle;
        }
        int[][] out = new int[stages.length][];
        boolean changed = false;
        for (int s = 0; s < stages.length; s++) {
            if (stages[s] == null) {
                continue;
            }
            int[] stageWords = stages[s];
            ModuleAnalysis stageAnalysis = analyses[s];
            Map<Integer, Set<Integer>> removals = new LinkedHashMap<>();
            if (dropClip) {
                stageAnalysis.clip.removalMembers.forEach((struct, member) ->
                        removals.computeIfAbsent(struct, key -> new LinkedHashSet<>()).add(member));
            }
            if (dropCull) {
                stageAnalysis.cull.removalMembers.forEach((struct, member) ->
                        removals.computeIfAbsent(struct, key -> new LinkedHashSet<>()).add(member));
            }
            if (!removals.isEmpty()) {
                stageWords = applyRemovals(stageWords, removals);
            }
            stageWords = stripCapability(stageWords, dropClip, dropCull);
            out[s] = stageWords;
            changed |= stageWords != stages[s];
        }
        if (!changed) {
            return bundle;
        }
        return new SpirvModuleBundle(
                out[0], out[1], stages[2] == null ? null : out[2]);
    }

    /**
     * Whether one built-in's declaration may be dropped bundle-wide for a
     * disabled feature: every stage that declares it must clear the tail
     * verdict matching the removal set ({@code joint} for the two built-ins
     * together, the alone verdict for one), and a stage that declares it not
     * at all has nothing to clear.
     */
    private static boolean droppable(ModuleAnalysis[] analyses, boolean clip, boolean joint) {
        for (ModuleAnalysis analysis : analyses) {
            if (analysis == null) {
                continue;
            }
            BuiltInAnalysis builtIn = clip ? analysis.clip : analysis.cull;
            if (builtIn.declared == 0) {
                continue;
            }
            if (joint ? !builtIn.eliminable : !builtIn.eliminableAlone) {
                return false;
            }
        }
        return true;
    }

    /**
     * Removes the {@code OpCapability} instructions naming the dropped
     * built-ins. A capability instruction carries no id and is referenced by
     * nothing, so the removal shifts no other instruction's meaning. Returns
     * the input array when no named capability is present.
     */
    private static int[] stripCapability(int[] words, boolean clip, boolean cull) {
        boolean present = false;
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (opcode == OP_CAPABILITY && wordCount >= 2
                    && ((clip && words[i + 1] == CAPABILITY_CLIP_DISTANCE)
                            || (cull && words[i + 1] == CAPABILITY_CULL_DISTANCE))) {
                present = true;
                break;
            }
            i += wordCount;
        }
        if (!present) {
            return words;
        }
        // The output only drops instructions, so it never outgrows the input:
        // a plain word buffer replaces the boxed list and stream unboxing.
        int[] out = new int[words.length];
        int count = 0;
        for (int k = 0; k < 5; k++) {
            out[count++] = words[k];
        }
        i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            boolean drop = opcode == OP_CAPABILITY && wordCount >= 2
                    && ((clip && words[i + 1] == CAPABILITY_CLIP_DISTANCE)
                            || (cull && words[i + 1] == CAPABILITY_CULL_DISTANCE));
            if (!drop) {
                for (int k = 0; k < wordCount; k++) {
                    out[count++] = words[i + k];
                }
            }
            i += wordCount;
        }
        while (i < words.length) {
            out[count++] = words[i];
            i++;
        }
        return Arrays.copyOf(out, count);
    }

    private static boolean limitsUsable(int maxClip, int maxCull, int maxCombined) {
        return maxClip > 0 && maxCull > 0 && maxCombined > 0;
    }

    private static boolean fits(int clip, int cull, int maxClip, int maxCull, int maxCombined) {
        return clip <= maxClip && cull <= maxCull && clip + cull <= maxCombined;
    }

    /** The size one built-in may shrink to in one module, or -1 when it must not shrink. */
    private static int target(BuiltInAnalysis builtIn) {
        if (!builtIn.provable || builtIn.declared == 0 || builtIn.sharedTypeSite) {
            // A shared array type's length serves both built-ins: shrinking it
            // for this one would shrink it for the other, whose need is its
            // own. The limits rewrite therefore never touches a shared site;
            // only the member removals (which rewrite no length) may act on it.
            return -1;
        }
        return Math.max(1, builtIn.needed);
    }

    /**
     * The bundle-wide target for one built-in: -1 when no stage declares it or
     * any declaring stage fails the proof; otherwise the largest proven need,
     * at least 1.
     */
    private static int bundleTarget(ModuleAnalysis[] analyses, boolean clip) {
        int target = -1;
        for (ModuleAnalysis analysis : analyses) {
            if (analysis == null) {
                continue;
            }
            BuiltInAnalysis builtIn = clip ? analysis.clip : analysis.cull;
            if (builtIn.declared == 0) {
                continue;
            }
            if (!builtIn.provable || builtIn.sharedTypeSite) {
                // A shared site's length is not this built-in's alone to
                // shrink (see target()); the bundle target stays untrimmed.
                return -1;
            }
            target = Math.max(target, Math.max(1, builtIn.needed));
        }
        return target;
    }

    /**
     * Whether one built-in may be eliminated bundle-wide: at least one stage
     * declares it, and every stage that declares it may remove its own
     * declaration. A stage that declares it in a form elimination cannot
     * take (the standalone variable form, a non-tail member, any access at
     * all) keeps the built-in declared in every stage, exactly as a proof
     * failure keeps the bundle target untrimmed.
     */
    private static boolean bundleEliminable(ModuleAnalysis[] analyses, boolean clip) {
        boolean declared = false;
        for (ModuleAnalysis analysis : analyses) {
            if (analysis == null) {
                continue;
            }
            BuiltInAnalysis builtIn = clip ? analysis.clip : analysis.cull;
            if (builtIn.declared == 0) {
                continue;
            }
            declared = true;
            if (!builtIn.eliminable) {
                return false;
            }
        }
        return declared;
    }

    /** The declared size one built-in reads as after applying {@code target} (-1 = no trim). */
    private static int postDeclared(BuiltInAnalysis builtIn, int target) {
        int post = builtIn.fixedDeclared;
        for (int siteLength : builtIn.siteLengths.values()) {
            post = Math.max(post, target < 0 ? siteLength : Math.min(siteLength, target));
        }
        return post;
    }

    // ------------------------------------------------------------------
    // Analysis

    private static final class BuiltInAnalysis {
        int declared;
        /** Largest declared size among sites that are not OpTypeArray (vector / scalar forms). */
        int fixedDeclared;
        /** Array type id -> declared length, for the sites this built-in owns in this module. */
        final Map<Integer, Integer> siteLengths = new LinkedHashMap<>();
        int needed;
        boolean provable = true;
        /** Struct type id -> member index, for the sites in the struct-member form. */
        final Map<Integer, Integer> memberSites = new LinkedHashMap<>();
        /** A standalone variable-form declaration site exists. */
        boolean standaloneSite;
        /**
         * One of this built-in's array sites is an {@code OpTypeArray} the other
         * distance built-in also declares through (shaderc emits a single
         * {@code float[1]} array type for the gl_PerVertex block's clip and cull
         * members alike). The shared type's length can never be rewritten for
         * one built-in without rewriting the other, so the limits path leaves
         * it alone ({@link #target} refuses a shared site); the member-removal
         * paths never touch the type at all, so for them the sharing is only an
         * access-attribution question, settled in the proof scan.
         */
        boolean sharedTypeSite;
        /** One struct carries this built-in at two different member indices. */
        boolean memberSiteConflict;
        /** A composite extract / insert selected this built-in's member as a whole value. */
        boolean memberValueTaken;
        /**
         * The base eligibility, before any tail verdict: the proof held with a
         * needed size of 0 and every site is a removable struct member.
         */
        boolean baseEligible;
        /** Settled after the proof: the declaration may be removed outright. */
        boolean eliminable;
        /**
         * The removal verdict for this built-in ALONE: base-eligible, and in
         * every owning struct its member is the struct's last, so removing it
         * while the other built-in's member stays renumbers nothing. The
         * joint {@link #eliminable} verdict cannot answer that question - it
         * is settled over both built-ins' members together (in the usual
         * gl_PerVertex order the clip member is not the tail, the cull member
         * behind it is), and the disabled-feature drop removes one built-in
         * while the other's feature may be enabled and its member must stay.
         */
        boolean eliminableAlone;
        /** Struct type id -> member index to remove; filled when base-eligible. */
        final Map<Integer, Integer> removalMembers = new LinkedHashMap<>();
    }

    private static final class ModuleAnalysis {
        final BuiltInAnalysis clip = new BuiltInAnalysis();
        final BuiltInAnalysis cull = new BuiltInAnalysis();
        /** Array type id -> [element type id, length constant id, instruction start]. */
        final Map<Integer, int[]> arrayTypes = new LinkedHashMap<>();
        /** Constant id -> [type id, value] for OpConstant; spec constants map to null values. */
        final Map<Integer, int[]> constants = new LinkedHashMap<>();
        final Set<Integer> specConstants = new LinkedHashSet<>();
        /** Array type ids declared through by both distance built-ins (see {@link BuiltInAnalysis#sharedTypeSite}). */
        final Set<Integer> sharedArrayTypes = new LinkedHashSet<>();
    }

    private static ModuleAnalysis analyzeModule(int[] words) {
        ModuleAnalysis analysis = new ModuleAnalysis();
        Map<Integer, Integer> intWidths = new LinkedHashMap<>();
        Map<Integer, Integer> vectorWidths = new LinkedHashMap<>();
        Map<Integer, Integer> arrayElement = new LinkedHashMap<>();
        Map<Integer, int[]> structMembers = new LinkedHashMap<>();
        Map<Integer, Map<Integer, Integer>> memberBuiltIns = new LinkedHashMap<>();
        Map<Integer, Integer> variableBuiltIns = new LinkedHashMap<>();
        Map<Integer, Integer> pointerPointee = new LinkedHashMap<>();
        Map<Integer, int[]> variables = new LinkedHashMap<>(); // id -> [pointer type id]
        Set<Integer> typeIds = new LinkedHashSet<>();
        Map<Integer, Integer> resultTypes = new LinkedHashMap<>(); // id -> its result type id

        // Pass 1: declarations - types, constants, decorations, variables.
        int i = 5; // skip header
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            switch (opcode) {
                case OP_TYPE_INT -> {
                    typeIds.add(words[i + 1]);
                    intWidths.put(words[i + 1], words[i + 2]);
                }
                case OP_TYPE_VECTOR -> {
                    typeIds.add(words[i + 1]);
                    vectorWidths.put(words[i + 1], words[i + 3]);
                }
                case OP_TYPE_ARRAY -> {
                    typeIds.add(words[i + 1]);
                    arrayElement.put(words[i + 1], words[i + 2]);
                    analysis.arrayTypes.put(words[i + 1],
                            new int[]{words[i + 2], words[i + 3], i});
                }
                case OP_TYPE_RUNTIME_ARRAY -> {
                    typeIds.add(words[i + 1]);
                    arrayElement.put(words[i + 1], words[i + 2]);
                }
                case OP_TYPE_STRUCT -> {
                    typeIds.add(words[i + 1]);
                    int[] members = new int[wordCount - 2];
                    for (int m = 0; m < members.length; m++) {
                        members[m] = words[i + 2 + m];
                    }
                    structMembers.put(words[i + 1], members);
                }
                case OP_TYPE_POINTER -> {
                    typeIds.add(words[i + 1]);
                    pointerPointee.put(words[i + 1], words[i + 3]);
                }
                case OP_CONSTANT -> analysis.constants.put(words[i + 2],
                        new int[]{words[i + 1], words[i + 3]});
                case OP_SPEC_CONSTANT -> analysis.specConstants.add(words[i + 2]);
                case OP_DECORATE -> {
                    if (words[i + 2] == DECORATION_BUILT_IN) {
                        variableBuiltIns.put(words[i + 1], words[i + 3]);
                    }
                }
                case OP_MEMBER_DECORATE -> {
                    if (words[i + 3] == DECORATION_BUILT_IN) {
                        memberBuiltIns.computeIfAbsent(words[i + 1], key -> new LinkedHashMap<>())
                                .put(words[i + 2], words[i + 4]);
                    }
                }
                case OP_VARIABLE -> variables.put(words[i + 2], new int[]{words[i + 1]});
                default -> {
                }
            }
            i += wordCount;
        }
        // Result types follow the standard layout (result type id, result id)
        // of the id-producing instructions whose results can carry a tracked
        // type; the type set keeps literals and value ids from being mistaken
        // for one.
        i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (wordCount >= 3 && typeIds.contains(words[i + 1]) && isTrackedProducer(opcode)) {
                resultTypes.put(words[i + 2], words[i + 1]);
            }
            i += wordCount;
        }

        // Declaration sites, mirroring the gate reflection's read: variables
        // carrying the built-in, and built-in members of structs a variable
        // points at (through an array of structs for the geometry in/out form).
        Map<Integer, Integer> siteOwner = new LinkedHashMap<>(); // array type id -> built-in
        Set<Integer> reachedStructs = new LinkedHashSet<>();
        for (Map.Entry<Integer, int[]> entry : variables.entrySet()) {
            int pointee = pointerPointee.getOrDefault(entry.getValue()[0], -1);
            int base = unwrap(pointee, arrayElement);
            if (structMembers.containsKey(base)) {
                reachedStructs.add(base);
            }
            Integer variableBuiltIn = variableBuiltIns.get(entry.getKey());
            if (variableBuiltIn != null
                    && (variableBuiltIn == BUILT_IN_CLIP_DISTANCE
                            || variableBuiltIn == BUILT_IN_CULL_DISTANCE)) {
                addSite(analysis, siteOwner, variableBuiltIn, pointee, intWidths, vectorWidths,
                        -1, -1);
            }
        }
        for (int structId : reachedStructs) {
            Map<Integer, Integer> builtIns = memberBuiltIns.getOrDefault(structId, Map.of());
            int[] members = structMembers.get(structId);
            for (Map.Entry<Integer, Integer> member : builtIns.entrySet()) {
                int memberIndex = member.getKey();
                if (memberIndex < 0 || memberIndex >= members.length) {
                    continue;
                }
                // Only the two distance built-ins are sites. A gl_PerVertex
                // block also decorates Position and PointSize, and addSite's
                // clip/else split would otherwise fold them into the cull
                // analysis - inflating its declared size with the position
                // vector's width and registering member sites that are not
                // cull's. (The variable-form loop above filters the same
                // way; the hand-built fixtures never decorated Position, so
                // the fold stayed latent until real modules were analysed.)
                if (member.getValue() != BUILT_IN_CLIP_DISTANCE
                        && member.getValue() != BUILT_IN_CULL_DISTANCE) {
                    continue;
                }
                addSite(analysis, siteOwner, member.getValue(), members[memberIndex],
                        intWidths, vectorWidths, structId, memberIndex);
            }
        }

        proveAccesses(words, analysis, resultTypes, pointerPointee, arrayElement,
                structMembers, memberBuiltIns, siteOwner, intWidths);
        settleEligibility(words, analysis, structMembers, memberBuiltIns);
        return analysis;
    }

    private static void addSite(ModuleAnalysis analysis, Map<Integer, Integer> siteOwner,
            int builtIn, int declaredTypeId,
            Map<Integer, Integer> intWidths, Map<Integer, Integer> vectorWidths,
            int structId, int memberIndex) {
        BuiltInAnalysis target = builtIn == BUILT_IN_CLIP_DISTANCE ? analysis.clip : analysis.cull;
        // The declaration's form, recorded before any early return below:
        // elimination reads it even for a site whose length cannot resolve
        // (such a site fails the proof, which vetoes elimination anyway).
        if (structId >= 0) {
            Integer previous = target.memberSites.putIfAbsent(structId, memberIndex);
            if (previous != null && previous != memberIndex) {
                target.memberSiteConflict = true;
            }
        } else {
            target.standaloneSite = true;
        }
        int[] array = analysis.arrayTypes.get(declaredTypeId);
        if (array != null) {
            Integer length = constantValue(analysis, array[1], intWidths);
            if (length == null) {
                // A length reflection cannot resolve (a specialisation
                // constant) cannot be rewritten on a proof either.
                target.provable = false;
                return;
            }
            Integer previousOwner = siteOwner.putIfAbsent(declaredTypeId, builtIn);
            if (previousOwner != null && previousOwner != builtIn) {
                // One array type serving both built-ins (shaderc's single
                // float[1] for the gl_PerVertex clip and cull members): its
                // length cannot be rewritten for one built-in without
                // rewriting the other, so the limits path refuses the site
                // (see target()), but the declaration itself is still
                // recorded for both. The member-removal paths never rewrite
                // the type - they take the members out of their structs and
                // leave the type unreferenced - so for them the proof runs
                // on, with the scan attributing accesses through the shared
                // type to the member the access actually selects, and to
                // both built-ins where no member selection exists to read.
                analysis.sharedArrayTypes.add(declaredTypeId);
                analysis.clip.sharedTypeSite = true;
                analysis.cull.sharedTypeSite = true;
                target.siteLengths.put(declaredTypeId, length);
                target.declared = Math.max(target.declared, length);
                return;
            }
            target.siteLengths.put(declaredTypeId, length);
            target.declared = Math.max(target.declared, length);
            return;
        }
        // Vector / scalar declarations state a size but offer no array length
        // to rewrite; they bind the post-trim read at their own size.
        int fixed = vectorWidths.getOrDefault(declaredTypeId, 1);
        target.fixedDeclared = Math.max(target.fixedDeclared, fixed);
        target.declared = Math.max(target.declared, fixed);
    }

    /**
     * The opcodes whose results this walk classifies by type: the producers
     * that can yield a pointer to / a value of a tracked type. Anything else
     * producing an id yields scalars, images or functions - never a tracked
     * type - so it needs no entry.
     */
    private static boolean isTrackedProducer(int opcode) {
        return switch (opcode) {
            case OP_UNDEF, OP_VARIABLE, OP_FUNCTION_PARAMETER, OP_LOAD,
                    OP_ACCESS_CHAIN, OP_IN_BOUNDS_ACCESS_CHAIN,
                    OP_PTR_ACCESS_CHAIN, OP_IN_BOUNDS_PTR_ACCESS_CHAIN,
                    OP_FUNCTION_CALL, OP_PHI, OP_SELECT, OP_COPY_OBJECT,
                    OP_COMPOSITE_CONSTRUCT, OP_COMPOSITE_EXTRACT, OP_COMPOSITE_INSERT -> true;
            default -> false;
        };
    }

    /** The OpConstant value of {@code id} when it is a 32-bit integer constant, else null. */
    private static Integer constantValue(ModuleAnalysis analysis, int id,
            Map<Integer, Integer> intWidths) {
        int[] constant = analysis.constants.get(id);
        if (constant == null || analysis.specConstants.contains(id)) {
            return null;
        }
        Integer width = intWidths.get(constant[0]);
        if (width == null || width != 32) {
            return null;
        }
        return constant[1];
    }

    private static int unwrap(int typeId, Map<Integer, Integer> arrayElement) {
        int current = typeId;
        while (arrayElement.containsKey(current)) {
            current = arrayElement.get(current);
        }
        return current;
    }

    // ------------------------------------------------------------------
    // The access proof

    /**
     * Scans the function bodies and bounds every access to each owned array
     * type. Classification is by result type: the tracked sets are every id
     * whose type is a pointer to an owned array, a pointer to (an array of)
     * an owning struct, a value of an owning struct, or a value of an owned
     * array - however the id was produced.
     */
    private static void proveAccesses(int[] words, ModuleAnalysis analysis,
            Map<Integer, Integer> resultTypes, Map<Integer, Integer> pointerPointee,
            Map<Integer, Integer> arrayElement, Map<Integer, int[]> structMembers,
            Map<Integer, Map<Integer, Integer>> memberBuiltIns,
            Map<Integer, Integer> siteOwner, Map<Integer, Integer> intWidths) {
        // Structs that own at least one tracked built-in member.
        Set<Integer> owningStructs = new LinkedHashSet<>();
        for (Map.Entry<Integer, Map<Integer, Integer>> entry : memberBuiltIns.entrySet()) {
            for (int builtIn : entry.getValue().values()) {
                if (builtIn == BUILT_IN_CLIP_DISTANCE || builtIn == BUILT_IN_CULL_DISTANCE) {
                    owningStructs.add(entry.getKey());
                }
            }
        }
        // Per built-in tracked id sets.
        Map<Integer, Set<Integer>> arrayPointers = new LinkedHashMap<>();
        Map<Integer, Set<Integer>> arrayValues = new LinkedHashMap<>();
        Set<Integer> structPointers = new LinkedHashSet<>();
        Set<Integer> structValues = new LinkedHashSet<>();
        for (Map.Entry<Integer, Integer> entry : resultTypes.entrySet()) {
            int id = entry.getKey();
            int typeId = entry.getValue();
            Integer owner = siteOwner.get(typeId);
            if (owner != null) {
                arrayValues.computeIfAbsent(owner, key -> new LinkedHashSet<>()).add(id);
                if (analysis.sharedArrayTypes.contains(typeId)) {
                    // A value of the shared array type can be either built-in's
                    // member value; with no member selection to read, the scan
                    // must charge its uses to both.
                    arrayValues.computeIfAbsent(
                            owner == BUILT_IN_CLIP_DISTANCE
                                    ? BUILT_IN_CULL_DISTANCE : BUILT_IN_CLIP_DISTANCE,
                            key -> new LinkedHashSet<>()).add(id);
                }
            }
            if (owningStructs.contains(typeId)) {
                structValues.add(id);
            }
            Integer pointee = pointerPointee.get(typeId);
            if (pointee == null) {
                continue;
            }
            Integer arrayOwner = siteOwner.get(pointee);
            if (arrayOwner != null) {
                arrayPointers.computeIfAbsent(arrayOwner, key -> new LinkedHashSet<>()).add(id);
                if (analysis.sharedArrayTypes.contains(pointee)) {
                    arrayPointers.computeIfAbsent(
                            arrayOwner == BUILT_IN_CLIP_DISTANCE
                                    ? BUILT_IN_CULL_DISTANCE : BUILT_IN_CLIP_DISTANCE,
                            key -> new LinkedHashSet<>()).add(id);
                }
            }
            if (owningStructs.contains(unwrap(pointee, arrayElement))) {
                structPointers.add(id);
            }
        }

        Scan scan = new Scan(arrayPointers, arrayValues, structPointers, structValues,
                resultTypes, pointerPointee, arrayElement, structMembers,
                memberBuiltIns, siteOwner, intWidths, analysis.sharedArrayTypes);
        boolean inFunction = false;
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (opcode == OP_FUNCTION) {
                inFunction = true;
                i += wordCount;
                continue;
            }
            if (opcode == OP_FUNCTION_END) {
                inFunction = false;
                i += wordCount;
                continue;
            }
            if (inFunction && opcode != OP_FUNCTION_PARAMETER) {
                scanInstruction(words, i, wordCount, opcode, analysis, scan);
            }
            i += wordCount;
        }
    }

    /** The tracked id sets and type maps one module's proof scan works over. */
    private record Scan(
            Map<Integer, Set<Integer>> arrayPointers,
            Map<Integer, Set<Integer>> arrayValues,
            Set<Integer> structPointers,
            Set<Integer> structValues,
            Map<Integer, Integer> resultTypes,
            Map<Integer, Integer> pointerPointee,
            Map<Integer, Integer> arrayElement,
            Map<Integer, int[]> structMembers,
            Map<Integer, Map<Integer, Integer>> memberBuiltIns,
            Map<Integer, Integer> siteOwner,
            Map<Integer, Integer> intWidths,
            Set<Integer> sharedArrayTypes) {

        boolean isTrackedPointer(int id) {
            if (structPointers.contains(id)) {
                return true;
            }
            for (Set<Integer> ids : arrayPointers.values()) {
                if (ids.contains(id)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static BuiltInAnalysis builtIn(ModuleAnalysis analysis, int builtIn) {
        return builtIn == BUILT_IN_CLIP_DISTANCE ? analysis.clip : analysis.cull;
    }

    private static void failBoth(ModuleAnalysis analysis) {
        analysis.clip.provable = false;
        analysis.cull.provable = false;
    }

    /** Records one proven element access, or fails the proof when the index is not a constant. */
    private static void recordElementIndex(ModuleAnalysis analysis, int builtIn,
            Integer index) {
        if (index == null || index < 0) {
            builtIn(analysis, builtIn).provable = false;
        } else {
            BuiltInAnalysis target = builtIn(analysis, builtIn);
            target.needed = Math.max(target.needed, index + 1);
        }
    }

    private static void scanInstruction(int[] words, int i, int wordCount, int opcode,
            ModuleAnalysis analysis, Scan scan) {
        switch (opcode) {
            case OP_PTR_ACCESS_CHAIN, OP_IN_BOUNDS_PTR_ACCESS_CHAIN -> {
                // Pointer arithmetic defeats the type-based classification
                // (an element pointer can be advanced past its element), so
                // its presence anywhere fails both proofs.
                failBoth(analysis);
            }
            case OP_ACCESS_CHAIN, OP_IN_BOUNDS_ACCESS_CHAIN -> scanChain(words, i, wordCount, analysis, scan);
            case OP_LOAD -> failIfTrackedPointer(analysis, scan, words[i + 3]);
            case OP_STORE -> failIfTrackedPointer(analysis, scan, words[i + 1]);
            case OP_COPY_MEMORY, OP_COPY_MEMORY_SIZED -> {
                failIfTrackedPointer(analysis, scan, words[i + 1]);
                failIfTrackedPointer(analysis, scan, words[i + 2]);
            }
            case OP_COMPOSITE_EXTRACT -> {
                int composite = words[i + 3];
                for (Map.Entry<Integer, Set<Integer>> entry : scan.arrayValues().entrySet()) {
                    if (entry.getValue().contains(composite) && wordCount >= 5) {
                        // Composite indices are literals by construction.
                        recordElementIndex(analysis, entry.getKey(), words[i + 4]);
                    }
                }
                if (scan.structValues().contains(composite) && wordCount >= 6) {
                    Integer builtIn = memberBuiltIn(scan, composite, words[i + 4]);
                    if (builtIn != null) {
                        recordElementIndex(analysis, builtIn, words[i + 5]);
                    }
                }
                if (scan.structValues().contains(composite) && wordCount == 5) {
                    // The member taken out as a whole value: no element index
                    // is recorded (the value's own uses are classified by its
                    // type and scanned in turn, so the shrink proof is not
                    // affected), but the member itself is spoken for - the
                    // extract's literal index would dangle if the member were
                    // removed, so elimination is vetoed for that built-in.
                    Integer builtIn = memberBuiltIn(scan, composite, words[i + 4]);
                    if (builtIn != null) {
                        builtIn(analysis, builtIn).memberValueTaken = true;
                    }
                }
            }
            case OP_COMPOSITE_INSERT -> {
                int composite = words[i + 4];
                for (Map.Entry<Integer, Set<Integer>> entry : scan.arrayValues().entrySet()) {
                    if (entry.getValue().contains(composite) && wordCount >= 6) {
                        recordElementIndex(analysis, entry.getKey(), words[i + 5]);
                    }
                }
                if (scan.structValues().contains(composite) && wordCount >= 7) {
                    Integer builtIn = memberBuiltIn(scan, composite, words[i + 5]);
                    if (builtIn != null) {
                        recordElementIndex(analysis, builtIn, words[i + 6]);
                    }
                }
                if (scan.structValues().contains(composite) && wordCount == 6) {
                    // The member replaced as a whole value: the insert-side
                    // counterpart of the whole-member extract above.
                    Integer builtIn = memberBuiltIn(scan, composite, words[i + 5]);
                    if (builtIn != null) {
                        builtIn(analysis, builtIn).memberValueTaken = true;
                    }
                }
            }
            case OP_FUNCTION_CALL, OP_PHI, OP_SELECT, OP_COPY_OBJECT,
                    OP_COMPOSITE_CONSTRUCT,
                    OP_RETURN, OP_RETURN_VALUE, OP_VECTOR_SHUFFLE -> {
                // Uses that hand a tracked id to a same-typed result or
                // parameter: the receiving id is classified by its own type
                // and its uses are scanned in turn. Vector shuffle operands
                // are vectors, never tracked pointers. Nothing to check.
            }
            case OP_LINE -> {
                // Debug lines carry literal line/column operands that are not
                // id uses.
            }
            default -> {
                // Any other instruction using a tracked id in an operand the
                // walk has not accounted for fails the proof for the built-in
                // that owns the id: unrecognised shapes are not trimmed over.
                int from = isResultProducing(opcode) ? i + 3 : i + 1;
                for (int w = from; w < i + wordCount; w++) {
                    int operand = words[w];
                    for (Map.Entry<Integer, Set<Integer>> entry : scan.arrayPointers().entrySet()) {
                        if (entry.getValue().contains(operand)) {
                            builtIn(analysis, entry.getKey()).provable = false;
                        }
                    }
                    for (Map.Entry<Integer, Set<Integer>> entry : scan.arrayValues().entrySet()) {
                        if (entry.getValue().contains(operand)) {
                            builtIn(analysis, entry.getKey()).provable = false;
                        }
                    }
                    if (scan.structPointers().contains(operand)
                            || scan.structValues().contains(operand)) {
                        failBoth(analysis);
                    }
                }
            }
        }
    }

    /**
     * Walks one access chain's index path through the type structure of its
     * base: a step into an owned array type is an element access of that
     * built-in (its index must be a resolvable constant), a step into a
     * struct selects a member (struct indices are constants in valid SPIR-V),
     * a step into an unowned array is free (the geometry vertex index), and
     * anything else ends the path - the owned array is unreachable from
     * there. Chains whose base is not a tracked pointer cannot reach an
     * owned array either and are skipped.
     */
    private static void scanChain(int[] words, int i, int wordCount,
            ModuleAnalysis analysis, Scan scan) {
        int base = words[i + 3];
        if (!scan.isTrackedPointer(base)) {
            return;
        }
        Integer baseType = scan.resultTypes().get(base);
        Integer pointee = baseType == null ? null : scan.pointerPointee().get(baseType);
        if (pointee == null) {
            failBoth(analysis);
            return;
        }
        int current = pointee;
        // The distance built-in the latest struct step selected, when it
        // selected one: an access chain reaches a member's array through the
        // member selection itself, so the element index behind it belongs to
        // that member's built-in even when the array type is the shared one
        // the other built-in also declares through.
        Integer memberOwner = null;
        for (int w = i + 4; w < i + wordCount; w++) {
            Integer owner = scan.siteOwner().get(current);
            if (owner != null) {
                Integer index = constantValue(analysis, words[w], scan.intWidths());
                if (scan.sharedArrayTypes().contains(current)) {
                    if (memberOwner != null) {
                        recordElementIndex(analysis, memberOwner, index);
                    } else {
                        // No member selection to read (a pointer straight at
                        // the shared array): the access is charged to both.
                        recordElementIndex(analysis, BUILT_IN_CLIP_DISTANCE, index);
                        recordElementIndex(analysis, BUILT_IN_CULL_DISTANCE, index);
                    }
                } else {
                    recordElementIndex(analysis, owner, index);
                }
                int[] array = analysis.arrayTypes.get(current);
                if (array == null) {
                    return;
                }
                current = array[0];
                memberOwner = null;
                continue;
            }
            int[] members = scan.structMembers().get(current);
            if (members != null) {
                Integer memberIndex = constantValue(analysis, words[w], scan.intWidths());
                if (memberIndex == null || memberIndex < 0 || memberIndex >= members.length) {
                    failBoth(analysis);
                    return;
                }
                Integer selected = scan.memberBuiltIns()
                        .getOrDefault(current, Map.of()).get(memberIndex);
                memberOwner = selected != null
                        && (selected == BUILT_IN_CLIP_DISTANCE
                                || selected == BUILT_IN_CULL_DISTANCE)
                        ? selected : null;
                current = members[memberIndex];
                continue;
            }
            Integer element = scan.arrayElement().get(current);
            if (element != null) {
                current = element;
                memberOwner = null;
                continue;
            }
            return;
        }
    }

    /**
     * Whether any member of a struct carries the clip or cull built-in.
     * A plain loop, not a stream: this runs once per composite construct /
     * constant composite naming a struct type in the module, on the pack
     * compile path, and the member map holds at most the struct's members.
     * Iteration order and short-circuiting match the stream form it
     * replaces, including unboxing each value as it is reached.
     */
    private static boolean carriesClipOrCull(Map<Integer, Integer> members) {
        for (Integer member : members.values()) {
            if (member == BUILT_IN_CLIP_DISTANCE
                    || member == BUILT_IN_CULL_DISTANCE) {
                return true;
            }
        }
        return false;
    }

    /**
     * Settles, per built-in, whether its declaration may be removed outright.
     * The candidate shape is narrow: the access proof held with a needed size
     * of exactly 0, every declaration site is the struct-member form, no
     * composite extract / insert takes the member as a whole value, and no
     * struct value of an owning struct is built wholesale (a composite
     * construct or a constant composite would keep naming the removed member
     * in its constituent count). On top of that, the members the surviving
     * candidates would take out of any one struct must jointly form that
     * struct's tail - removing a middle member would renumber every member
     * after it, and with them every literal index and member decoration this
     * walk does not rewrite - and at least one member must stay.
     */
    private static void settleEligibility(int[] words, ModuleAnalysis analysis,
            Map<Integer, int[]> structMembers,
            Map<Integer, Map<Integer, Integer>> memberBuiltIns) {
        BuiltInAnalysis[] builtIns = {analysis.clip, analysis.cull};
        for (BuiltInAnalysis builtIn : builtIns) {
            builtIn.baseEligible = builtIn.provable && builtIn.needed == 0 && builtIn.declared > 0
                    && !builtIn.standaloneSite && !builtIn.memberSiteConflict
                    && !builtIn.memberValueTaken && !builtIn.memberSites.isEmpty();
            builtIn.eliminable = builtIn.baseEligible;
        }
        Set<Integer> builtStructs = new LinkedHashSet<>();
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if ((opcode == OP_COMPOSITE_CONSTRUCT || opcode == OP_CONSTANT_COMPOSITE
                    || opcode == OP_SPEC_CONSTANT_COMPOSITE) && wordCount >= 3) {
                Map<Integer, Integer> members = memberBuiltIns.get(words[i + 1]);
                if (members != null && structMembers.containsKey(words[i + 1])
                        && carriesClipOrCull(members)) {
                    builtStructs.add(words[i + 1]);
                }
            }
            i += wordCount;
        }
        // The alone verdicts, settled before the joint tail loop below can
        // clear the joint flags: this built-in's member must be the last
        // member of every struct that carries it, with at least one member
        // staying, and no wholesale-built struct among them.
        for (BuiltInAnalysis builtIn : builtIns) {
            if (!builtIn.baseEligible) {
                continue;
            }
            builtIn.eliminableAlone = true;
            for (Map.Entry<Integer, Integer> site : builtIn.memberSites.entrySet()) {
                int[] members = structMembers.get(site.getKey());
                if (members == null || builtStructs.contains(site.getKey())
                        || members.length < 2
                        || site.getValue().intValue() != members.length - 1) {
                    builtIn.eliminableAlone = false;
                    break;
                }
            }
        }
        Set<Integer> structs = new LinkedHashSet<>();
        for (BuiltInAnalysis builtIn : builtIns) {
            if (builtIn.eliminable) {
                structs.addAll(builtIn.memberSites.keySet());
            }
        }
        for (int structId : structs) {
            int[] members = structMembers.get(structId);
            Set<Integer> removed = new LinkedHashSet<>();
            for (BuiltInAnalysis builtIn : builtIns) {
                if (builtIn.eliminable) {
                    Integer member = builtIn.memberSites.get(structId);
                    if (member != null) {
                        removed.add(member);
                    }
                }
            }
            boolean tail = members != null && !builtStructs.contains(structId)
                    && members.length - removed.size() >= 1;
            for (int k = 0; tail && k < removed.size(); k++) {
                tail = removed.contains(members.length - 1 - k);
            }
            if (!tail) {
                for (BuiltInAnalysis builtIn : builtIns) {
                    if (builtIn.memberSites.containsKey(structId)) {
                        builtIn.eliminable = false;
                    }
                }
            }
        }
        for (BuiltInAnalysis builtIn : builtIns) {
            if (builtIn.baseEligible) {
                // Filled on the base verdict, not the joint one: the
                // disabled-feature drop removes a caller-chosen subset and
                // gates on its own (joint or alone) tail verdicts; the
                // limits path's eliminate() keeps gating on eliminable.
                builtIn.removalMembers.putAll(builtIn.memberSites);
            }
        }
    }

    /** The built-in a struct value's member carries, or null when it is not a tracked one. */
    private static Integer memberBuiltIn(Scan scan, int structValueId, int memberIndex) {
        Integer structType = scan.resultTypes().get(structValueId);
        if (structType == null) {
            return null;
        }
        Integer builtIn = scan.memberBuiltIns()
                .getOrDefault(structType, Map.of()).get(memberIndex);
        return builtIn != null
                && (builtIn == BUILT_IN_CLIP_DISTANCE || builtIn == BUILT_IN_CULL_DISTANCE)
                ? builtIn : null;
    }

    /**
     * Whether the opcode's instructions carry the (result type, result id)
     * header - which for this scan only decides where operand scanning
     * starts.
     */
    private static boolean isResultProducing(int opcode) {
        return switch (opcode) {
            case OP_STORE, OP_COPY_MEMORY, OP_COPY_MEMORY_SIZED, OP_FUNCTION_CALL -> false;
            default -> true;
        };
    }

    /** A whole-object access through a tracked pointer fails the owning built-ins' proofs. */
    private static void failIfTrackedPointer(ModuleAnalysis analysis, Scan scan, int pointer) {
        for (Map.Entry<Integer, Set<Integer>> entry : scan.arrayPointers().entrySet()) {
            if (entry.getValue().contains(pointer)) {
                builtIn(analysis, entry.getKey()).provable = false;
            }
        }
        if (scan.structPointers().contains(pointer)) {
            failBoth(analysis);
        }
    }

    // ------------------------------------------------------------------
    // The rewrite

    /**
     * Removes the declarations of the eliminable built-ins named by
     * {@code clip} / {@code cull}: the member drops out of its
     * {@code OpTypeStruct} and its {@code OpMemberDecorate} /
     * {@code OpMemberName} go with it. The members removed from one struct
     * form its tail (the eligibility rule), so every surviving member keeps
     * its index and every other instruction - access chains, composite
     * extracts, decorations of surviving members - is copied verbatim. No id
     * is created, so the header bound is untouched. Returns the input array
     * when nothing is removed.
     */
    private static int[] eliminate(int[] words, ModuleAnalysis analysis,
            boolean clip, boolean cull) {
        Map<Integer, Set<Integer>> removals = new LinkedHashMap<>();
        if (clip && analysis.clip.eliminable) {
            analysis.clip.removalMembers.forEach((struct, member) ->
                    removals.computeIfAbsent(struct, key -> new LinkedHashSet<>()).add(member));
        }
        if (cull && analysis.cull.eliminable) {
            analysis.cull.removalMembers.forEach((struct, member) ->
                    removals.computeIfAbsent(struct, key -> new LinkedHashSet<>()).add(member));
        }
        if (removals.isEmpty()) {
            return words;
        }
        return applyRemovals(words, removals);
    }

    /**
     * The member-removal walk {@link #eliminate} shares with the
     * disabled-feature drop: drops the named members out of their
     * {@code OpTypeStruct}s and takes their {@code OpMemberDecorate} /
     * {@code OpMemberName} instructions with them. The caller owns the
     * verdict that the named members form a removable tail set; every other
     * instruction is copied verbatim and no id is created.
     */
    private static int[] applyRemovals(int[] words, Map<Integer, Set<Integer>> removals) {
        // The output only drops members and their decorations, so it never
        // outgrows the input: a plain word buffer replaces the boxed list
        // and stream unboxing.
        int[] out = new int[words.length];
        int count = 0;
        for (int k = 0; k < 5; k++) {
            out[count++] = words[k];
        }
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            // One-word instructions (OpReturn, OpFunctionEnd) carry no target
            // id at all; the lookups below are only for the three instruction
            // shapes that name a struct in their first operand.
            Set<Integer> removedMembers = wordCount >= 2 ? removals.get(words[i + 1]) : null;
            boolean drop = removedMembers != null && wordCount >= 3
                    && (opcode == OP_MEMBER_DECORATE || opcode == OP_MEMBER_NAME)
                    && removedMembers.contains(words[i + 2]);
            if (!drop) {
                if (opcode == OP_TYPE_STRUCT && removedMembers != null) {
                    out[count++] = ((wordCount - removedMembers.size()) << 16) | opcode;
                    out[count++] = words[i + 1];
                    for (int m = 0; m < wordCount - 2; m++) {
                        if (!removedMembers.contains(m)) {
                            out[count++] = words[i + 2 + m];
                        }
                    }
                } else {
                    for (int k = 0; k < wordCount; k++) {
                        out[count++] = words[i + k];
                    }
                }
            }
            i += wordCount;
        }
        while (i < words.length) {
            out[count++] = words[i];
            i++;
        }
        return Arrays.copyOf(out, count);
    }

    /**
     * Repoints each owned array type whose declared length exceeds its target
     * at a fresh constant of the target length, inserted directly after the
     * original length constant. Returns the input array when nothing shrinks.
     */
    private static int[] rewrite(int[] words, ModuleAnalysis analysis,
            int clipTarget, int cullTarget) {
        Map<Integer, Integer> newLengths = new LinkedHashMap<>(); // array type id -> target
        collectShrink(analysis.clip, clipTarget, newLengths, analysis.sharedArrayTypes);
        collectShrink(analysis.cull, cullTarget, newLengths, analysis.sharedArrayTypes);
        if (newLengths.isEmpty()) {
            return words;
        }
        // Insertion points: the word just past each original length constant.
        // Several array types can share one length constant, so a position
        // can carry several insertions.
        Map<Integer, List<Integer>> insertAfter = new LinkedHashMap<>();
        Map<Integer, Integer> newConstantIds = new LinkedHashMap<>(); // array type id -> new id
        Map<Integer, int[]> newConstants = new LinkedHashMap<>(); // new id -> [type id, value]
        int bound = words[3];
        for (Map.Entry<Integer, Integer> entry : newLengths.entrySet()) {
            int[] array = analysis.arrayTypes.get(entry.getKey());
            int lengthId = array[1];
            int[] constant = analysis.constants.get(lengthId);
            int constStart = findConstantInstruction(words, lengthId);
            int constWordCount = (words[constStart] >>> 16) & 0xFFFF;
            int newId = bound++;
            newConstantIds.put(entry.getKey(), newId);
            insertAfter.computeIfAbsent(constStart + constWordCount, key -> new ArrayList<>())
                    .add(newId);
            // The new constant reuses the original's type and carries the target.
            newConstants.put(newId, new int[]{constant[0], entry.getValue()});
        }
        int[] out = new int[words.length + newLengths.size() * 4];
        // The five header words are copied verbatim (word 0 is the magic
        // number, not an instruction header); the bound is raised at the end.
        System.arraycopy(words, 0, out, 0, 5);
        int o = 5;
        int w = 5;
        while (w < words.length) {
            int wordCount = (words[w] >>> 16) & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            int opcode = words[w] & 0xFFFF;
            int instructionStart = w;
            for (int k = 0; k < wordCount; k++) {
                out[o++] = words[w++];
            }
            if (opcode == OP_TYPE_ARRAY && newConstantIds.containsKey(words[instructionStart + 1])) {
                out[o - wordCount + 3] = newConstantIds.get(words[instructionStart + 1]);
            }
            List<Integer> inserted = insertAfter.get(w);
            if (inserted != null) {
                for (int newId : inserted) {
                    int[] constant = newConstants.get(newId);
                    out[o++] = (4 << 16) | OP_CONSTANT;
                    out[o++] = constant[0];
                    out[o++] = newId;
                    out[o++] = constant[1];
                }
            }
        }
        while (w < words.length) {
            out[o++] = words[w++];
        }
        out[3] = bound;
        return out;
    }

    private static void collectShrink(BuiltInAnalysis builtIn, int target,
            Map<Integer, Integer> newLengths, Set<Integer> sharedArrayTypes) {
        if (target < 0) {
            return;
        }
        for (Map.Entry<Integer, Integer> site : builtIn.siteLengths.entrySet()) {
            if (site.getValue() > target && !sharedArrayTypes.contains(site.getKey())) {
                // A shared type is never repointed: its length is the other
                // built-in's declared size too (see BuiltInAnalysis#sharedTypeSite).
                newLengths.put(site.getKey(), target);
            }
        }
    }

    /** The instruction start of the OpConstant with result id {@code constantId}. */
    private static int findConstantInstruction(int[] words, int constantId) {
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (opcode == OP_CONSTANT && words[i + 2] == constantId) {
                return i;
            }
            i += wordCount;
        }
        throw new IllegalStateException("length constant " + constantId + " not found");
    }
}
