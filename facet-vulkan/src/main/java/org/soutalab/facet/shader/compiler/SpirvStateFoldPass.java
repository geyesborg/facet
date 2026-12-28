/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * SPIR-V specialization pass for low-frequency pack frame state (seat 1 of
 * SPEC-CONST-SCOPE-2026-12-06): loads of named members of the pack uniform
 * block whose value the active state profile pins to zero
 * ({@code rainStrength}, {@code wetness}, {@code thunderStrength},
 * {@code isEyeInWater}, {@code nightVision}, {@code blindness},
 * {@code darknessFactor}, {@code darknessLightFactor} in the clear /
 * above-water / no-effect profile) are rewritten from
 * {@code OpLoad(OpAccessChain(block, member))} to
 * {@code OpCopyObject(zeroConstant)}, so the driver's own constant folding
 * and dead-code elimination can drop the guarded branches, selects and
 * texture fetches behind those uniforms without any GLSL recompile.
 *
 * <p>Two emission forms are folded: the per-member access-chain form above,
 * and the whole-block form CI shaderc actually emits — one
 * {@code OpLoad} of the block variable itself followed by
 * {@code OpCompositeExtract(blockLoad, member)} per member read. Extracts
 * whose single literal index names a folded member are rewritten to
 * {@code OpCopyObject(zeroConstant)} of the extract's result type the same
 * way; the block load itself is left in place (it becomes dead when every
 * extract folds, and the driver removes it).
 *
 * <p>The rewrite is value-exact: in a frame whose live state equals the
 * profile, the uniform block carries exactly the pinned zeros, so the folded
 * module computes bit-identical output to the unfolded one. A module folded
 * for a profile must only be bound while the frame state matches that
 * profile; selecting and caching variants per state bucket is the caller's
 * contract (the compiler hook is probe-gated until that selection exists).
 *
 * <p>Pure function over SPIR-V word arrays; idempotent; preserves section
 * ordering and the ID bound. A load is folded only when every link is
 * resolved statically: the block variable is identified by its
 * DescriptorSet/Binding decorations, the access chain carries exactly one
 * constant index in the folded member set, the load has no memory operands,
 * and a zero constant ({@code OpConstantNull} or an all-zero
 * {@code OpConstant}) of the load's result type already exists in the
 * module. Anything unresolved is left untouched.
 */
public final class SpirvStateFoldPass {

    private static final int SPIRV_MAGIC = 0x07230203;

    // SPIR-V opcodes
    private static final int OP_CONSTANT = 43;
    private static final int OP_CONSTANT_NULL = 46;
    private static final int OP_VARIABLE = 59;
    private static final int OP_LOAD = 61;
    private static final int OP_ACCESS_CHAIN = 65;
    private static final int OP_COMPOSITE_EXTRACT = 81;
    private static final int OP_IN_BOUNDS_ACCESS_CHAIN = 66;
    private static final int OP_DECORATE = 71;
    private static final int OP_COPY_OBJECT = 83;

    // SPIR-V decorations
    private static final int DECORATION_DESCRIPTOR_SET = 34;
    private static final int DECORATION_BINDING = 33;

    // Storage classes
    private static final int STORAGE_UNIFORM = 2;

    /** The outcome of a fold: the (possibly rewritten) words and the counts the caller logs. */
    public record Result(int[] words, int stateLoads, int foldedLoads) {
    }

    private SpirvStateFoldPass() {
    }

    /**
     * Folds loads of {@code memberIndices} of the set-0 uniform block bound
     * at {@code uboBinding} to the zero constant of each load's result type.
     *
     * @param words         SPIR-V module words of one stage
     * @param uboBinding    descriptor binding of the pack uniform block in set 0
     * @param memberIndices block member indices the active profile pins to zero
     * @return the rewritten words (the input array itself when nothing folded)
     */
    public static Result fold(int[] words, int uboBinding, Set<Integer> memberIndices) {
        if (words == null || words.length < 5 || words[0] != SPIRV_MAGIC
                || memberIndices == null || memberIndices.isEmpty()) {
            return new Result(words, 0, 0);
        }

        Map<Integer, Integer> bindingOf = new HashMap<>();
        Map<Integer, Integer> setOf = new HashMap<>();
        Map<Integer, Integer> variableStorage = new HashMap<>();
        Map<Integer, Long> constantIntValue = new HashMap<>();
        Map<Integer, Integer> zeroConstantOfType = new HashMap<>();
        // chain result id -> {base variable id, first index value} for single-index chains
        Map<Integer, long[]> singleIndexChain = new HashMap<>();
        // load result id -> pointer id it loads from (for whole-block loads)
        Map<Integer, Integer> loadPointerOf = new HashMap<>();

        int i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (wc <= 0) {
                break;
            }
            switch (op) {
                case OP_DECORATE -> {
                    if (wc >= 4) {
                        int target = words[i + 1];
                        int decoration = words[i + 2];
                        if (decoration == DECORATION_BINDING) {
                            bindingOf.put(target, words[i + 3]);
                        } else if (decoration == DECORATION_DESCRIPTOR_SET) {
                            setOf.put(target, words[i + 3]);
                        }
                    }
                }
                case OP_VARIABLE -> {
                    if (wc >= 4) {
                        variableStorage.put(words[i + 2], words[i + 3]);
                    }
                }
                case OP_CONSTANT -> {
                    if (wc >= 4) {
                        int typeId = words[i + 1];
                        int resultId = words[i + 2];
                        boolean allZero = true;
                        long value = 0;
                        for (int k = 3; k < wc; k++) {
                            if (words[i + k] != 0) {
                                allZero = false;
                            }
                            if (k == 3) {
                                value = words[i + k] & 0xFFFFFFFFL;
                            }
                        }
                        constantIntValue.put(resultId, value);
                        if (allZero) {
                            zeroConstantOfType.putIfAbsent(typeId, resultId);
                        }
                    }
                }
                case OP_CONSTANT_NULL -> {
                    if (wc >= 3) {
                        zeroConstantOfType.putIfAbsent(words[i + 1], words[i + 2]);
                        constantIntValue.put(words[i + 2], 0L);
                    }
                }
                case OP_LOAD -> {
                    if (wc >= 4) {
                        loadPointerOf.put(words[i + 2], words[i + 3]);
                    }
                }
                case OP_ACCESS_CHAIN, OP_IN_BOUNDS_ACCESS_CHAIN -> {
                    if (wc == 5) {
                        Long index = constantIntValue.get(words[i + 4]);
                        if (index != null) {
                            singleIndexChain.put(words[i + 2],
                                    new long[]{words[i + 3], index});
                        }
                    }
                }
                default -> {
                }
            }
            i += wc;
        }

        int uboVariable = -1;
        for (Map.Entry<Integer, Integer> entry : variableStorage.entrySet()) {
            if (entry.getValue() != STORAGE_UNIFORM) {
                continue;
            }
            Integer binding = bindingOf.get(entry.getKey());
            Integer set = setOf.get(entry.getKey());
            if (binding != null && binding == uboBinding && (set == null || set == 0)) {
                uboVariable = entry.getKey();
                break;
            }
        }
        if (uboVariable < 0) {
            return new Result(words, 0, 0);
        }

        // Whole-block form: results of OpLoad directly from the block variable.
        java.util.Set<Integer> blockLoadResults = new java.util.HashSet<>();
        for (Map.Entry<Integer, Integer> entry : loadPointerOf.entrySet()) {
            if (entry.getValue() == uboVariable) {
                blockLoadResults.add(entry.getKey());
            }
        }

        // Rebuild pass: folded access-chain loads keep their 4-word slot, but a
        // folded OpCompositeExtract shrinks from 5 words to the 4 words of
        // OpCopyObject, so the output is compacted into a fresh array.
        int[] out = new int[words.length];
        System.arraycopy(words, 0, out, 0, 5);
        int o = 5;
        int stateLoads = 0;
        int foldedLoads = 0;
        i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (wc <= 0) {
                System.arraycopy(words, i, out, o, words.length - i);
                o += words.length - i;
                break;
            }
            Integer foldZero = null;
            if (op == OP_LOAD && wc == 4) {
                long[] chain = singleIndexChain.get(words[i + 3]);
                if (chain != null && chain[0] == uboVariable
                        && chain[1] >= 0 && chain[1] <= Integer.MAX_VALUE
                        && memberIndices.contains((int) chain[1])) {
                    stateLoads++;
                    foldZero = zeroConstantOfType.get(words[i + 1]);
                }
            } else if (op == OP_COMPOSITE_EXTRACT && wc == 5
                    && blockLoadResults.contains(words[i + 3])
                    && memberIndices.contains(words[i + 4])) {
                stateLoads++;
                foldZero = zeroConstantOfType.get(words[i + 1]);
            }
            if (foldZero != null) {
                out[o] = (4 << 16) | OP_COPY_OBJECT;
                out[o + 1] = words[i + 1];
                out[o + 2] = words[i + 2];
                out[o + 3] = foldZero;
                o += 4;
                foldedLoads++;
            } else {
                System.arraycopy(words, i, out, o, wc);
                o += wc;
            }
            i += wc;
        }
        if (foldedLoads == 0) {
            return new Result(words, stateLoads, 0);
        }
        int[] compacted = o == out.length ? out : java.util.Arrays.copyOf(out, o);
        return new Result(compacted, stateLoads, foldedLoads);
    }

    /** A resolved fold target: the uniform block's binding and the member indices to fold. */
    public record FoldTarget(int binding, Set<Integer> memberIndices) {
    }

    /**
     * Resolves the fold target for {@code fieldNames} from a lowered
     * fragment source: the {@code FacetModUniforms} block the translator
     * emitted (in layout order) supplies both the descriptor binding and
     * each field's member index, so the fold follows whatever layout the
     * translator produced for the program. Returns {@code null} when the
     * source carries no such block or none of the named fields.
     */
    public static FoldTarget resolveTarget(String loweredFragment, Set<String> fieldNames) {
        if (loweredFragment == null || fieldNames == null || fieldNames.isEmpty()) {
            return null;
        }
        // The block requires the FacetModUniforms literal, so its
        // absence proves there is no block to find. When present, one
        // indexOf("binding") candidate pass parses exactly the block
        // grammar where that literal already matched, instead of a
        // regex scan retrying at every character of the fragment; a
        // refused candidate advances by one, so a block starting
        // inside it is still found, and the first block that parses
        // wins exactly as the leftmost regex match did. The grammar
        // is binding\s*=\s*(\d+)\s*,\s*std140\)\s*uniform\s+
        // FacetModUniforms\s*\{([^}]*)\}: regex whitespace is the
        // isAsciiWhitespace set (a non-breaking-space gap never
        // matches), the binding digits are ASCII and read in place,
        // the body runs to the first '}' and a block with no closing
        // brace does not match. Each greedy run is disjoint from
        // what follows it, so this parse rules exactly as the
        // pattern did, including a glued FacetModUniforms2 name and
        // a candidate inside a longer word (xbinding) still matching.
        if (!loweredFragment.contains("FacetModUniforms")) {
            return null;
        }
        int[] block = findPackBlock(loweredFragment);
        if (block == null) {
            return null;
        }
        int binding = block[0];
        int bodyStart = block[1];
        int bodyEnd = block[2];
        Set<Integer> members = new java.util.HashSet<>();
        // Scan the block body in place instead of copying it out and
        // splitting, trimming and regex-stripping a fresh string per
        // declaration at every program compile. The rulings are the
        // same: ';' separates declarations, an ASCII-blank segment
        // takes no member index (a control or em-space pad is not
        // ASCII whitespace and stays), one trailing [...] group comes
        // off the name, and the name is the ASCII-trimmed text after
        // the last plain space. Only the name itself is copied, for
        // the field-set lookup.
        int index = -1;
        int segmentStart = bodyStart;
        while (true) {
            int semi = loweredFragment.indexOf(';', segmentStart);
            int segmentEnd = semi < 0 || semi > bodyEnd ? bodyEnd : semi;
            int start = segmentStart;
            int end = segmentEnd;
            while (start < end && isAsciiWhitespace(loweredFragment.charAt(start))) {
                start++;
            }
            while (end > start && isAsciiWhitespace(loweredFragment.charAt(end - 1))) {
                end--;
            }
            if (start < end) {
                index++;
                int nameEnd = end;
                if (loweredFragment.charAt(end - 1) == ']') {
                    // The old suffix pattern \[[^]]*\]\s*$ on the
                    // trimmed declaration: the match is the leftmost
                    // '[' after the last ']' before the final one,
                    // because [^]]* cannot cross a ']' and the
                    // trimmed end leaves no \s* tail. No such '['
                    // (wetness], wetness[[2]]) strips nothing, and
                    // [2][3] strips only [3].
                    int afterLastClose = start;
                    for (int i = end - 2; i >= start; i--) {
                        if (loweredFragment.charAt(i) == ']') {
                            afterLastClose = i + 1;
                            break;
                        }
                    }
                    for (int i = afterLastClose; i < end - 1; i++) {
                        if (loweredFragment.charAt(i) == '[') {
                            nameEnd = i;
                            break;
                        }
                    }
                }
                int nameStart = start;
                for (int i = nameEnd - 1; i >= start; i--) {
                    if (loweredFragment.charAt(i) == ' ') {
                        nameStart = i + 1;
                        break;
                    }
                }
                while (nameStart < nameEnd && isAsciiWhitespace(loweredFragment.charAt(nameStart))) {
                    nameStart++;
                }
                while (nameEnd > nameStart && isAsciiWhitespace(loweredFragment.charAt(nameEnd - 1))) {
                    nameEnd--;
                }
                if (fieldNames.contains(loweredFragment.substring(nameStart, nameEnd))) {
                    members.add(index);
                }
            }
            if (segmentEnd == bodyEnd) {
                break;
            }
            segmentStart = segmentEnd + 1;
        }
        return members.isEmpty() ? null : new FoldTarget(binding, Set.copyOf(members));
    }

    /**
     * The first {@code FacetModUniforms} block in {@code source} as
     * binding, body start and body end, or {@code null}. Parses
     * exactly the block grammar at each {@code binding} occurrence;
     * the binding digits are read in place, and a binding past the
     * int range refuses with the {@code parseInt} message once the
     * whole block has matched, as the pattern-plus-parseInt form did.
     */
    private static int[] findPackBlock(String source) {
        int length = source.length();
        for (int at = source.indexOf("binding"); at >= 0;
                at = source.indexOf("binding", at + 1)) {
            int i = skipAsciiWhitespace(source, at + "binding".length());
            if (i >= length || source.charAt(i) != '=') {
                continue;
            }
            i = skipAsciiWhitespace(source, i + 1);
            int bindingStart = i;
            long value = 0;
            boolean overflow = false;
            while (i < length && source.charAt(i) >= '0' && source.charAt(i) <= '9') {
                if (!overflow) {
                    value = value * 10 + (source.charAt(i) - '0');
                    overflow = value > Integer.MAX_VALUE;
                }
                i++;
            }
            if (i == bindingStart) {
                continue;
            }
            int bindingEnd = i;
            i = skipAsciiWhitespace(source, i);
            if (i >= length || source.charAt(i) != ',') {
                continue;
            }
            i = skipAsciiWhitespace(source, i + 1);
            if (!source.startsWith("std140)", i)) {
                continue;
            }
            i = skipAsciiWhitespace(source, i + "std140)".length());
            if (!source.startsWith("uniform", i)) {
                continue;
            }
            i += "uniform".length();
            if (i >= length || !isAsciiWhitespace(source.charAt(i))) {
                continue;
            }
            i = skipAsciiWhitespace(source, i);
            if (!source.startsWith("FacetModUniforms", i)) {
                continue;
            }
            i = skipAsciiWhitespace(source, i + "FacetModUniforms".length());
            if (i >= length || source.charAt(i) != '{') {
                continue;
            }
            int bodyEnd = source.indexOf('}', i + 1);
            if (bodyEnd < 0) {
                continue;
            }
            if (overflow) {
                throw new NumberFormatException("For input string: \""
                        + source.substring(bindingStart, bindingEnd) + "\"");
            }
            return new int[] {(int) value, i + 1, bodyEnd};
        }
        return null;
    }

    private static int skipAsciiWhitespace(String source, int i) {
        while (i < source.length() && isAsciiWhitespace(source.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
    }
}
