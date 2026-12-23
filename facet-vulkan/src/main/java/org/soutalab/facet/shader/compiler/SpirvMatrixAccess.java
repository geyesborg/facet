package org.soutalab.facet.shader.compiler;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Finds the pointers that lead into a matrix, as {@code gbufferProjectionInverse[2].zw} does.
 *
 * <p>The FP16 passes keep a loaded matrix at FP32. A column or element read on its own is just as
 * precision-critical: the last two z/w terms of an inverse projection nearly cancel at a distance,
 * so rounding them moves every reconstructed view position.
 */
final class SpirvMatrixAccess {

    private static final int HEADER_WORDS = 5;
    private static final int OP_TYPE_FIRST = 19;
    private static final int OP_TYPE_MATRIX = 24;
    private static final int OP_TYPE_STRUCT = 30;
    private static final int OP_TYPE_LAST = 39;
    private static final int OP_CONSTANT = 43;
    private static final int OP_FUNCTION_PARAMETER = 55;
    private static final int OP_VARIABLE = 59;
    private static final int OP_ACCESS_CHAIN = 65;
    private static final int OP_IN_BOUNDS_ACCESS_CHAIN = 66;

    private SpirvMatrixAccess() {
    }

    /** {@return the result ids of all access chains that end inside a matrix} */
    static Set<Integer> elementPointers(int[] words) {
        Map<Integer, Integer> typeOffset = new HashMap<>();
        Map<Integer, Integer> constant = new HashMap<>();
        Map<Integer, Integer> pointerType = new HashMap<>();
        Set<Integer> inside = new HashSet<>();
        for (int off = HEADER_WORDS; off < words.length; off += words[off] >>> 16) {
            int op = words[off] & 0xFFFF;
            if (op >= OP_TYPE_FIRST && op <= OP_TYPE_LAST) {
                typeOffset.put(words[off + 1], off);
            } else if (op == OP_CONSTANT) {
                constant.put(words[off + 2], words[off + 3]);
            } else if (op == OP_VARIABLE || op == OP_FUNCTION_PARAMETER) {
                pointerType.put(words[off + 2], words[off + 1]);
            } else if (op == OP_ACCESS_CHAIN || op == OP_IN_BOUNDS_ACCESS_CHAIN) {
                pointerType.put(words[off + 2], words[off + 1]);
                if (inside.contains(words[off + 3]) || stepsIntoMatrix(words, off, typeOffset, constant, pointerType)) {
                    inside.add(words[off + 2]);
                }
            }
        }
        return inside;
    }

    private static boolean stepsIntoMatrix(int[] words, int chain, Map<Integer, Integer> typeOffset,
                                           Map<Integer, Integer> constant, Map<Integer, Integer> pointerType) {
        int type = words[typeOffset.get(pointerType.get(words[chain + 3])) + 3]; // the base pointer's pointee
        int end = chain + (words[chain] >>> 16);
        for (int w = chain + 4; w < end; w++) {
            int declaration = typeOffset.get(type);
            int op = words[declaration] & 0xFFFF;
            if (op == OP_TYPE_MATRIX) {
                return true;
            }
            // A struct index is always a constant and picks the member type. Other composites have one element type.
            type = words[declaration + 2 + (op == OP_TYPE_STRUCT ? constant.get(words[w]) : 0)];
        }
        return false;
    }
}
