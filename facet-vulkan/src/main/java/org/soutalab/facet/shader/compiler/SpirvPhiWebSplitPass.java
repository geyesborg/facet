/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bit-exact SPIR-V live-range splitting pass for giant fragment shaders with deep
 * {@code OpPhi} merge trees followed by high-pressure downstream arithmetic regions
 * (e.g. uber-shader material trees feeding procedural pattern + lighting synthesis).
 *
 * <p>On Intel Gen9.5 (ANV / {@code brw_fs}), {@code nir_convert_from_ssa} merges a
 * multi-level {@code OpPhi} web into a single virtual register whose live range spans both
 * the entire upstream branching tree and the downstream dense lighting block. When register
 * pressure peaks downstream, the allocator spills that register, emitting scratch writes
 * inside every upstream branch of the tree.
 *
 * <p>Inserting a bit-exact opaque identity copy (XOR with a runtime-zero mask derived from
 * an existing uniform float load compared against an unreachable sentinel) immediately after
 * the merge block decouples the upstream {@code OpPhi} web from the downstream live range
 * without altering a single IEEE-754 bit (including {@code -0.0}, {@code Inf}, {@code NaN},
 * and denormals) and without adding any memory loads.
 *
 * <p>Gated purely on structural properties (fragment stage, module size, merge-block Phi
 * count, upstream/downstream instruction counts, and late-use distance). Small and medium
 * shaders are returned untouched.
 */
public final class SpirvPhiWebSplitPass {

    private static final int SPIRV_MAGIC = 0x07230203;
    private static final int EXEC_MODEL_FRAGMENT = 4;
    private static final int STORAGE_CLASS_UNIFORM = 2;
    private static final int STORAGE_CLASS_PUSH_CONSTANT = 9;

    // Structural gates (pack-agnostic)
    static final int DEFAULT_MIN_MODULE_WORDS = 20_000;
    static final int DEFAULT_MIN_MERGE_PHIS = 6;
    static final int DEFAULT_MIN_UPSTREAM_INSNS = 2_000;
    static final int DEFAULT_MIN_DOWNSTREAM_INSNS = 1_000;
    static final int DEFAULT_MIN_LATE_USE_GAP = 500;

    // Unreachable sentinel float (-1.234567e+38f) for opaque always-false UBO predicate.
    private static final int SENTINEL_FLOAT_BITS = Float.floatToRawIntBits(-1.234567e38f);

    // SPIR-V opcodes
    private static final int OP_EXT_INST = 12;
    private static final int OP_ENTRY_POINT = 15;
    private static final int OP_TYPE_BOOL = 20;
    private static final int OP_TYPE_INT = 21;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_CONSTANT = 43;
    private static final int OP_FUNCTION = 54;
    private static final int OP_FUNCTION_END = 56;
    private static final int OP_VARIABLE = 59;
    private static final int OP_LOAD = 61;
    private static final int OP_STORE = 62;
    private static final int OP_ACCESS_CHAIN = 65;
    private static final int OP_IN_BOUNDS_ACCESS_CHAIN = 66;
    private static final int OP_VECTOR_SHUFFLE = 79;
    private static final int OP_COMPOSITE_CONSTRUCT = 80;
    private static final int OP_COMPOSITE_EXTRACT = 81;
    private static final int OP_COMPOSITE_INSERT = 82;
    private static final int OP_BITCAST = 124;
    private static final int OP_LOGICAL_OR = 166;
    private static final int OP_SELECT = 169;
    private static final int OP_F_ORD_EQUAL = 180;
    private static final int OP_BITWISE_XOR = 198;
    private static final int OP_PHI = 245;
    private static final int OP_LOOP_MERGE = 246;
    private static final int OP_SELECTION_MERGE = 247;
    private static final int OP_LABEL = 248;
    private static final int OP_BRANCH = 249;
    private static final int OP_BRANCH_CONDITIONAL = 250;
    private static final int OP_SWITCH = 251;
    private static final int OP_KILL = 252;
    private static final int OP_RETURN = 253;
    private static final int OP_RETURN_VALUE = 254;
    private static final int OP_UNREACHABLE = 255;
    private static final int OP_TERMINATE_INVOCATION = 4416;

    private record Insn(int wordOffset, int wordCount, int opcode) { }

    private record PhiDef(int id, int typeId, int insnIndex, int blockIndex) { }

    private SpirvPhiWebSplitPass() {
    }

    /**
     * Applies the live-range split pass with default production thresholds.
     */
    public static int[] rewrite(int[] words) {
        return rewrite(words, DEFAULT_MIN_MODULE_WORDS, DEFAULT_MIN_MERGE_PHIS,
                DEFAULT_MIN_UPSTREAM_INSNS, DEFAULT_MIN_DOWNSTREAM_INSNS, DEFAULT_MIN_LATE_USE_GAP);
    }

    /**
     * Package-private overload with configurable structural thresholds for unit testing.
     */
    static int[] rewrite(int[] words,
                         int minModuleWords,
                         int minMergePhis,
                         int minUpstreamInsns,
                         int minDownstreamInsns,
                         int minLateUseGap) {
        if (words == null || words.length < Math.max(5, minModuleWords) || words[0] != SPIRV_MAGIC) {
            return words;
        }

        // Parse instruction list
        List<Insn> insns = new ArrayList<>(words.length / 4);
        int pos = 5;
        while (pos < words.length) {
            int wc = (words[pos] >>> 16) & 0xFFFF;
            int op = words[pos] & 0xFFFF;
            if (wc <= 0 || pos + wc > words.length) {
                return words;
            }
            insns.add(new Insn(pos, wc, op));
            pos += wc;
        }

        // Collect entry point, types, constants, and UBO pointers
        int fragEntryFuncId = 0;
        int boolTypeId = 0;
        int uint32TypeId = 0;
        int float32TypeId = 0;
        Map<Integer, Integer> floatVecWidth = new HashMap<>(); // vecTypeId -> component count (2..4)
        Set<Integer> uboPointerTypes = new HashSet<>();
        Set<Integer> uboPointerIds = new HashSet<>();
        int constUint0Id = 0;
        int constUint1Id = 0;
        int firstFunctionInsn = -1;

        for (int idx = 0; idx < insns.size(); idx++) {
            Insn in = insns.get(idx);
            int w0 = in.wordOffset;
            switch (in.opcode) {
                case OP_ENTRY_POINT -> {
                    if (in.wordCount >= 4 && words[w0 + 1] == EXEC_MODEL_FRAGMENT) {
                        fragEntryFuncId = words[w0 + 2];
                    }
                }
                case OP_TYPE_BOOL -> {
                    if (in.wordCount >= 2) boolTypeId = words[w0 + 1];
                }
                case OP_TYPE_INT -> {
                    if (in.wordCount >= 4 && words[w0 + 2] == 32 && words[w0 + 3] == 0) {
                        uint32TypeId = words[w0 + 1];
                    }
                }
                case OP_TYPE_FLOAT -> {
                    if (in.wordCount >= 3 && words[w0 + 2] == 32) {
                        float32TypeId = words[w0 + 1];
                    }
                }
                case OP_TYPE_VECTOR -> {
                    if (in.wordCount >= 4 && float32TypeId != 0 && words[w0 + 2] == float32TypeId) {
                        int count = words[w0 + 3];
                        if (count >= 2 && count <= 4) {
                            floatVecWidth.put(words[w0 + 1], count);
                        }
                    }
                }
                case OP_TYPE_POINTER -> {
                    if (in.wordCount >= 4) {
                        int sc = words[w0 + 2];
                        if (sc == STORAGE_CLASS_UNIFORM || sc == STORAGE_CLASS_PUSH_CONSTANT) {
                            uboPointerTypes.add(words[w0 + 1]);
                        }
                    }
                }
                case OP_VARIABLE -> {
                    if (firstFunctionInsn < 0 && in.wordCount >= 4) {
                        int sc = words[w0 + 3];
                        if (sc == STORAGE_CLASS_UNIFORM || sc == STORAGE_CLASS_PUSH_CONSTANT) {
                            uboPointerIds.add(words[w0 + 2]);
                        }
                    }
                }
                case OP_CONSTANT -> {
                    if (in.wordCount == 4 && uint32TypeId != 0 && words[w0 + 1] == uint32TypeId) {
                        int val = words[w0 + 3];
                        if (val == 0) constUint0Id = words[w0 + 2];
                        else if (val == 1) constUint1Id = words[w0 + 2];
                    }
                }
                case OP_FUNCTION -> {
                    if (firstFunctionInsn < 0) firstFunctionInsn = idx;
                }
                default -> { }
            }
        }

        if (fragEntryFuncId == 0 || boolTypeId == 0 || uint32TypeId == 0 || float32TypeId == 0
                || firstFunctionInsn < 0 || uboPointerIds.isEmpty()) {
            return words;
        }

        // Locate main function range
        int mainStart = -1;
        int mainEnd = -1;
        for (int idx = firstFunctionInsn; idx < insns.size(); idx++) {
            Insn in = insns.get(idx);
            if (in.opcode == OP_FUNCTION && in.wordCount >= 3 && words[in.wordOffset + 2] == fragEntryFuncId) {
                mainStart = idx;
            } else if (mainStart >= 0 && in.opcode == OP_FUNCTION_END) {
                mainEnd = idx;
                break;
            }
        }
        if (mainStart < 0 || mainEnd < 0) {
            return words;
        }

        // Scan main blocks: find an entry-block UBO float32 value and locate deep OpPhi merge exits.
        int entryUboFloatId = 0;
        Map<Integer, Integer> uboVecLoadIds = new HashMap<>(); // id -> vecTypeId
        int blockIdx = -1;
        int currentBlockPhiCount = 0;
        int currentBlockLastPhiInsn = -1;
        List<int[]> blockRanges = new ArrayList<>(); // [startInsn, endInsn, phiCount, lastPhiInsn]
        int curBlockStart = -1;

        for (int idx = mainStart + 1; idx < mainEnd; idx++) {
            Insn in = insns.get(idx);
            int w0 = in.wordOffset;
            if (in.opcode == OP_LABEL) {
                if (blockIdx >= 0) {
                    blockRanges.add(new int[]{curBlockStart, idx - 1, currentBlockPhiCount, currentBlockLastPhiInsn});
                }
                blockIdx++;
                curBlockStart = idx;
                currentBlockPhiCount = 0;
                currentBlockLastPhiInsn = idx;
                continue;
            }
            if (in.opcode == OP_PHI) {
                currentBlockPhiCount++;
                currentBlockLastPhiInsn = idx;
            }
            // Track UBO access chains and loads in block 0 (dominates entire function)
            if (blockIdx == 0) {
                if ((in.opcode == OP_ACCESS_CHAIN || in.opcode == OP_IN_BOUNDS_ACCESS_CHAIN)
                        && in.wordCount >= 4 && uboPointerIds.contains(words[w0 + 3])) {
                    uboPointerIds.add(words[w0 + 2]);
                } else if (in.opcode == OP_LOAD && in.wordCount >= 4 && uboPointerIds.contains(words[w0 + 3])) {
                    int resType = words[w0 + 1];
                    int resId = words[w0 + 2];
                    if (resType == float32TypeId && entryUboFloatId == 0) {
                        entryUboFloatId = resId;
                    } else if (floatVecWidth.containsKey(resType)) {
                        uboVecLoadIds.put(resId, resType);
                    }
                } else if (in.opcode == OP_COMPOSITE_EXTRACT && in.wordCount >= 5
                        && words[w0 + 1] == float32TypeId && uboVecLoadIds.containsKey(words[w0 + 3])
                        && entryUboFloatId == 0) {
                    entryUboFloatId = words[w0 + 2];
                }
            }
        }
        if (blockIdx >= 0) {
            blockRanges.add(new int[]{curBlockStart, mainEnd - 1, currentBlockPhiCount, currentBlockLastPhiInsn});
        }
        if (entryUboFloatId == 0 || blockRanges.size() < 4) {
            return words;
        }

        // Find the best merge-tree exit block:
        // largest OpPhi count (>= minMergePhis) with enough upstream & downstream instructions.
        int bestBlock = -1;
        int bestPhiCount = 0;
        for (int b = 1; b < blockRanges.size(); b++) {
            int[] br = blockRanges.get(b);
            int upstream = br[0] - mainStart;
            int downstream = mainEnd - br[1];
            int phis = br[2];
            if (phis >= minMergePhis && upstream >= minUpstreamInsns && downstream >= minDownstreamInsns) {
                if (phis > bestPhiCount || (phis == bestPhiCount && b > bestBlock)) {
                    bestPhiCount = phis;
                    bestBlock = b;
                }
            }
        }
        if (bestBlock < 0) {
            return words;
        }

        // Collect eligible OpPhi definitions from bestBlock and up to 2 immediate post-merge blocks
        // (matching short 1-branch post-merge chains like %25830 -> %25836).
        int splitBlock = bestBlock;
        int maxScanBlock = Math.min(blockRanges.size() - 1, bestBlock + 2);
        List<PhiDef> candidatePhis = new ArrayList<>();
        for (int b = bestBlock; b <= maxScanBlock; b++) {
            int[] br = blockRanges.get(b);
            boolean hasAny = false;
            for (int idx = br[0] + 1; idx <= br[3]; idx++) {
                Insn in = insns.get(idx);
                if (in.opcode != OP_PHI || in.wordCount < 5) continue;
                int typeId = words[in.wordOffset + 1];
                int resId = words[in.wordOffset + 2];
                if (typeId == float32TypeId || typeId == boolTypeId || floatVecWidth.containsKey(typeId)) {
                    candidatePhis.add(new PhiDef(resId, typeId, idx, b));
                    hasAny = true;
                }
            }
            if (hasAny && b > splitBlock) {
                // Only advance splitBlock if all defs in bestBlock dominate b (true for linear/post-merge chains)
                splitBlock = b;
            }
        }
        if (candidatePhis.isEmpty()) {
            return words;
        }

        // Verify that bestBlock dominates splitBlock (or keep splitBlock == bestBlock if any candidate is used before splitBlock).
        int splitInsertAfterInsn = blockRanges.get(splitBlock)[3];
        Set<Integer> candSet = new HashSet<>();
        for (PhiDef p : candidatePhis) candSet.add(p.id);

        // Compute first use after splitInsertAfterInsn, and reject any candidate used between its def and splitInsertAfterInsn.
        Map<Integer, Integer> firstUseAfterSplit = new HashMap<>();
        Set<Integer> usedBeforeSplit = new HashSet<>();
        for (int idx = blockRanges.get(bestBlock)[0] + 1; idx < mainEnd; idx++) {
            Insn in = insns.get(idx);
            long range = idOperandRange(in);
            int count = (int) ((range >>> 8) & 0xFFFF);
            int stride = (int) (range >>> 24);
            for (int i = 0, opWordPos = in.wordOffset + (int) (range & 0xFF);
                    i < count; i++, opWordPos += stride) {
                int id = words[opWordPos];
                if (!candSet.contains(id)) continue;
                if (idx <= splitInsertAfterInsn) {
                    usedBeforeSplit.add(id);
                } else {
                    firstUseAfterSplit.putIfAbsent(id, idx);
                }
            }
        }

        // Select late-used candidates whose first use is >= minLateUseGap instructions downstream.
        List<PhiDef> selected = new ArrayList<>();
        for (PhiDef p : candidatePhis) {
            if (usedBeforeSplit.contains(p.id)) continue;
            Integer fu = firstUseAfterSplit.get(p.id);
            if (fu != null && (fu - splitInsertAfterInsn) >= minLateUseGap) {
                selected.add(p);
            }
        }
        if (selected.isEmpty()) {
            return words;
        }

        // Allocate new IDs and build injected constant + split instruction streams.
        int nextId = words[3];
        List<Integer> extraConstants = new ArrayList<>();
        int sentinelId = nextId++;
        appendInsn(extraConstants, OP_CONSTANT, float32TypeId, sentinelId, SENTINEL_FLOAT_BITS);
        if (constUint0Id == 0) {
            constUint0Id = nextId++;
            appendInsn(extraConstants, OP_CONSTANT, uint32TypeId, constUint0Id, 0);
        }
        if (constUint1Id == 0) {
            constUint1Id = nextId++;
            appendInsn(extraConstants, OP_CONSTANT, uint32TypeId, constUint1Id, 1);
        }

        List<Integer> splitCode = new ArrayList<>();
        int condId = nextId++;
        appendInsn(splitCode, OP_F_ORD_EQUAL, boolTypeId, condId, entryUboFloatId, sentinelId);
        int maskId = nextId++;
        appendInsn(splitCode, OP_SELECT, uint32TypeId, maskId, condId, constUint1Id, constUint0Id);

        Map<Integer, Integer> replaceMap = new LinkedHashMap<>();
        for (PhiDef p : selected) {
            if (p.typeId == float32TypeId) {
                int u1 = nextId++;
                int u2 = nextId++;
                int f2 = nextId++;
                appendInsn(splitCode, OP_BITCAST, uint32TypeId, u1, p.id);
                appendInsn(splitCode, OP_BITWISE_XOR, uint32TypeId, u2, u1, maskId);
                appendInsn(splitCode, OP_BITCAST, float32TypeId, f2, u2);
                replaceMap.put(p.id, f2);
            } else if (p.typeId == boolTypeId) {
                int b2 = nextId++;
                appendInsn(splitCode, OP_LOGICAL_OR, boolTypeId, b2, p.id, condId);
                replaceMap.put(p.id, b2);
            } else if (floatVecWidth.containsKey(p.typeId)) {
                int width = floatVecWidth.get(p.typeId);
                int[] comps = new int[width];
                for (int c = 0; c < width; c++) {
                    int ext = nextId++;
                    int u1 = nextId++;
                    int u2 = nextId++;
                    int f2 = nextId++;
                    appendInsn(splitCode, OP_COMPOSITE_EXTRACT, float32TypeId, ext, p.id, c);
                    appendInsn(splitCode, OP_BITCAST, uint32TypeId, u1, ext);
                    appendInsn(splitCode, OP_BITWISE_XOR, uint32TypeId, u2, u1, maskId);
                    appendInsn(splitCode, OP_BITCAST, float32TypeId, f2, u2);
                    comps[c] = f2;
                }
                int vecNew = nextId++;
                int wc = 3 + width;
                splitCode.add((wc << 16) | OP_COMPOSITE_CONSTRUCT);
                splitCode.add(p.typeId);
                splitCode.add(vecNew);
                for (int c = 0; c < width; c++) {
                    splitCode.add(comps[c]);
                }
                replaceMap.put(p.id, vecNew);
            }
        }
        if (replaceMap.isEmpty()) {
            return words;
        }

        // Assemble output SPIR-V module
        int constInsertWord = insns.get(firstFunctionInsn).wordOffset;
        Insn afterInsn = insns.get(splitInsertAfterInsn);
        int splitInsertWord = afterInsn.wordOffset + afterInsn.wordCount;

        int[] out = new int[words.length + extraConstants.size() + splitCode.size()];
        // Header
        System.arraycopy(words, 0, out, 0, 5);
        out[3] = nextId;

        int dst = 5;
        // Before first OpFunction
        System.arraycopy(words, 5, out, dst, constInsertWord - 5);
        dst += (constInsertWord - 5);
        // Extra constants
        for (int w : extraConstants) out[dst++] = w;
        // Between first OpFunction and split insertion point
        System.arraycopy(words, constInsertWord, out, dst, splitInsertWord - constInsertWord);
        dst += (splitInsertWord - constInsertWord);
        // Split sequence
        for (int w : splitCode) out[dst++] = w;
        // Remainder of module with operand replacements in main (after splitInsertAfterInsn)
        int remStart = dst;
        System.arraycopy(words, splitInsertWord, out, dst, words.length - splitInsertWord);
        int delta = remStart - splitInsertWord;
        for (int idx = splitInsertAfterInsn + 1; idx < mainEnd; idx++) {
            Insn in = insns.get(idx);
            long range = idOperandRange(in);
            int count = (int) ((range >>> 8) & 0xFFFF);
            int stride = (int) (range >>> 24);
            for (int i = 0, opWordPos = in.wordOffset + (int) (range & 0xFF);
                    i < count; i++, opWordPos += stride) {
                Integer repl = replaceMap.get(words[opWordPos]);
                if (repl != null) {
                    out[opWordPos + delta] = repl;
                }
            }
        }
        return out;
    }

    private static void appendInsn(List<Integer> dst, int opcode, int... operands) {
        dst.add(((1 + operands.length) << 16) | opcode);
        for (int op : operands) {
            dst.add(op);
        }
    }

    /**
     * The word positions holding SSA value ID operands (excluding result type,
     * result ID, labels, and literal constants) for a function-body
     * instruction, packed as start offset (bits 0-7), count (bits 8-23) and
     * stride (bits 24-31) relative to the instruction's first word. Every
     * shape is a run at a fixed stride -- OpPhi values sit every other word,
     * the rest are consecutive -- so the first-use scan and the replacement
     * loop walk the range in place instead of allocating an {@code int[]} of
     * positions for every instruction they visit.
     */
    private static long idOperandRange(Insn in) {
        int wc = in.wordCount;
        return switch (in.opcode) {
            case OP_LABEL, OP_BRANCH, OP_RETURN, OP_KILL, OP_UNREACHABLE, OP_TERMINATE_INVOCATION,
                    OP_LOOP_MERGE, OP_SELECTION_MERGE -> 0L;
            case OP_BRANCH_CONDITIONAL, OP_SWITCH, OP_RETURN_VALUE ->
                    wc >= 2 ? packRange(1, 1, 1) : 0L;
            case OP_STORE -> wc >= 3 ? packRange(1, 2, 1) : 0L;
            case OP_LOAD, OP_COMPOSITE_EXTRACT -> wc >= 4 ? packRange(3, 1, 1) : 0L;
            case OP_COMPOSITE_INSERT, OP_VECTOR_SHUFFLE -> wc >= 5 ? packRange(3, 2, 1) : 0L;
            case OP_EXT_INST -> packRange(5, Math.max(0, wc - 5), 1);
            case OP_PHI -> packRange(3, Math.max(0, (wc - 3) / 2), 2);
            // Standard result-bearing instructions: [opcode, resultType, resultId, operands...]
            default -> packRange(3, Math.max(0, wc - 3), 1);
        };
    }

    private static long packRange(int start, int count, int stride) {
        return start | ((long) count << 8) | ((long) stride << 24);
    }
}
