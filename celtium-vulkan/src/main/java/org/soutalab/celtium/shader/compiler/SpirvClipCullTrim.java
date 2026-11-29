/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 */
package org.soutalab.celtium.shader.compiler;

import org.soutalab.celtium.core.shader.SpirvModuleBundle;

import java.util.ArrayList;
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
 * <p>Pure functions of the word arrays; no device access - the limits arrive
 * as parameters, exactly as they do at the gate.
 */
public final class SpirvClipCullTrim {

    private SpirvClipCullTrim() {
    }

    // Opcodes (SPIR-V specification numbering; the reflection reader in
    // org.soutalab.celtium.vulkan.pack.SpirvReflection pins the shared subset).
    private static final int OP_UNDEF = 1;
    private static final int OP_LINE = 8;
    private static final int OP_TYPE_INT = 21;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_ARRAY = 28;
    private static final int OP_TYPE_RUNTIME_ARRAY = 29;
    private static final int OP_TYPE_STRUCT = 30;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_CONSTANT = 43;
    private static final int OP_SPEC_CONSTANT = 50;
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
    private static final int OP_VECTOR_SHUFFLE = 170;
    private static final int OP_PHI = 245;
    private static final int OP_RETURN = 253;
    private static final int OP_RETURN_VALUE = 254;

    private static final int DECORATION_BUILT_IN = 11;
    private static final int BUILT_IN_CLIP_DISTANCE = 3;
    private static final int BUILT_IN_CULL_DISTANCE = 4;

    /**
     * One module's clip/cull shape as this walk reads it: the declared sizes
     * (the largest declaration per built-in, the same doctrine the gate's
     * reflection applies), the proven needed sizes (the largest constant
     * element index used, plus one; 0 when the built-in is declared but never
     * accessed), and whether the proof held. A needed size is meaningful only
     * when the matching {@code provable} flag is set.
     */
    public record ModuleShape(int clipDeclared, int cullDeclared,
                              int clipNeeded, int cullNeeded,
                              boolean clipProvable, boolean cullProvable) {
    }

    /** {@return the module's clip/cull shape} - declared sizes and the proof outcome. */
    public static ModuleShape analyze(int[] words) {
        ModuleAnalysis analysis = analyzeModule(words);
        return new ModuleShape(
                analysis.clip.declared, analysis.cull.declared,
                analysis.clip.needed, analysis.cull.needed,
                analysis.clip.provable, analysis.cull.provable);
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
        int postClip = postDeclared(analysis.clip, clipTarget);
        int postCull = postDeclared(analysis.cull, cullTarget);
        if (!fits(postClip, postCull,
                maxClipDistances, maxCullDistances, maxCombinedClipAndCullDistances)) {
            return words;
        }
        if (postClip == analysis.clip.declared && postCull == analysis.cull.declared) {
            return words;
        }
        return rewrite(words, analysis, clipTarget, cullTarget);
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
        int clipTarget = bundleTarget(analyses, true);
        int cullTarget = bundleTarget(analyses, false);
        int postClip = 0;
        int postCull = 0;
        int declaredClip = 0;
        int declaredCull = 0;
        // The gate composes vertex + geometry only (stage indices 0 and 2).
        for (int s : new int[]{0, 2}) {
            if (analyses[s] == null) {
                continue;
            }
            postClip = Math.max(postClip, postDeclared(analyses[s].clip, clipTarget));
            postCull = Math.max(postCull, postDeclared(analyses[s].cull, cullTarget));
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
            trimmed[s] = rewrite(stages[s], analyses[s], clipTarget, cullTarget);
            changed |= trimmed[s] != stages[s];
        }
        if (!changed) {
            return bundle;
        }
        return new SpirvModuleBundle(
                trimmed[0], trimmed[1], stages[2] == null ? null : trimmed[2]);
    }

    private static boolean limitsUsable(int maxClip, int maxCull, int maxCombined) {
        return maxClip > 0 && maxCull > 0 && maxCombined > 0;
    }

    private static boolean fits(int clip, int cull, int maxClip, int maxCull, int maxCombined) {
        return clip <= maxClip && cull <= maxCull && clip + cull <= maxCombined;
    }

    /** The size one built-in may shrink to in one module, or -1 when it must not shrink. */
    private static int target(BuiltInAnalysis builtIn) {
        if (!builtIn.provable || builtIn.declared == 0) {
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
            if (!builtIn.provable) {
                return -1;
            }
            target = Math.max(target, Math.max(1, builtIn.needed));
        }
        return target;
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
    }

    private static final class ModuleAnalysis {
        final BuiltInAnalysis clip = new BuiltInAnalysis();
        final BuiltInAnalysis cull = new BuiltInAnalysis();
        /** Array type id -> [element type id, length constant id, instruction start]. */
        final Map<Integer, int[]> arrayTypes = new LinkedHashMap<>();
        /** Constant id -> [type id, value] for OpConstant; spec constants map to null values. */
        final Map<Integer, int[]> constants = new LinkedHashMap<>();
        final Set<Integer> specConstants = new LinkedHashSet<>();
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
                addSite(analysis, siteOwner, variableBuiltIn, pointee, intWidths, vectorWidths);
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
                addSite(analysis, siteOwner, member.getValue(), members[memberIndex],
                        intWidths, vectorWidths);
            }
        }

        proveAccesses(words, analysis, resultTypes, pointerPointee, arrayElement,
                structMembers, memberBuiltIns, siteOwner, intWidths);
        return analysis;
    }

    private static void addSite(ModuleAnalysis analysis, Map<Integer, Integer> siteOwner,
            int builtIn, int declaredTypeId,
            Map<Integer, Integer> intWidths, Map<Integer, Integer> vectorWidths) {
        BuiltInAnalysis target = builtIn == BUILT_IN_CLIP_DISTANCE ? analysis.clip : analysis.cull;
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
                // One array type serving both built-ins cannot be rewritten
                // for one without rewriting the other.
                analysis.clip.provable = false;
                analysis.cull.provable = false;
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
            }
            if (owningStructs.contains(unwrap(pointee, arrayElement))) {
                structPointers.add(id);
            }
        }

        Scan scan = new Scan(arrayPointers, arrayValues, structPointers, structValues,
                resultTypes, pointerPointee, arrayElement, structMembers,
                memberBuiltIns, siteOwner, intWidths);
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
            Map<Integer, Integer> intWidths) {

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
        for (int w = i + 4; w < i + wordCount; w++) {
            Integer owner = scan.siteOwner().get(current);
            if (owner != null) {
                recordElementIndex(analysis, owner,
                        constantValue(analysis, words[w], scan.intWidths()));
                int[] array = analysis.arrayTypes.get(current);
                if (array == null) {
                    return;
                }
                current = array[0];
                continue;
            }
            int[] members = scan.structMembers().get(current);
            if (members != null) {
                Integer memberIndex = constantValue(analysis, words[w], scan.intWidths());
                if (memberIndex == null || memberIndex < 0 || memberIndex >= members.length) {
                    failBoth(analysis);
                    return;
                }
                current = members[memberIndex];
                continue;
            }
            Integer element = scan.arrayElement().get(current);
            if (element != null) {
                current = element;
                continue;
            }
            return;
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
     * Repoints each owned array type whose declared length exceeds its target
     * at a fresh constant of the target length, inserted directly after the
     * original length constant. Returns the input array when nothing shrinks.
     */
    private static int[] rewrite(int[] words, ModuleAnalysis analysis,
            int clipTarget, int cullTarget) {
        Map<Integer, Integer> newLengths = new LinkedHashMap<>(); // array type id -> target
        collectShrink(analysis.clip, clipTarget, newLengths);
        collectShrink(analysis.cull, cullTarget, newLengths);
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
            Map<Integer, Integer> newLengths) {
        if (target < 0) {
            return;
        }
        for (Map.Entry<Integer, Integer> site : builtIn.siteLengths.entrySet()) {
            if (site.getValue() > target) {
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
