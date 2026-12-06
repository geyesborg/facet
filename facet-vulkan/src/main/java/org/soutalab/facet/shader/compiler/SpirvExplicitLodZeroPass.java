/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * SPIR-V optimization pass that rewrites implicit-LOD sampling instructions
 * ({@code OpImageSampleImplicitLod} / {@code OpImageSampleDrefImplicitLod}) targeting
 * single-mip ({@code mipLevels == 1}) descriptors into explicit-LOD 0.0 equivalents
 * ({@code OpImageSampleExplicitLod} / {@code OpImageSampleDrefExplicitLod} with
 * {@code ImageOperands = Lod (0x2), lod = 0.0f}).
 *
 * <p>For single-mip render targets ({@code mipmapEnabled == false}), implicit-LOD sampling
 * always clamps to level 0, yet forces fragment shader compilers (notably RADV/ACO) to
 * maintain Whole Quad Mode (WQM) and helper-lane derivatives for LOD computation. Lowering
 * those instructions to explicit LOD 0.0 is 100% visually equivalent while allowing the
 * backend to drop unnecessary WQM/derivative overhead.
 *
 * <p>Instructions carrying {@code Bias}, {@code Lod}, {@code Grad}, or {@code MinLod}
 * image operands are preserved untouched. Pure function over SPIR-V word arrays; idempotent
 * and strictly preserves SPIR-V module section ordering and ID bound invariants.
 */
public final class SpirvExplicitLodZeroPass {

    private static final int SPIRV_MAGIC = 0x07230203;

    // SPIR-V opcodes
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_CONSTANT = 43;
    private static final int OP_CONSTANT_NULL = 46;
    private static final int OP_FUNCTION = 54;
    private static final int OP_LOAD = 61;
    private static final int OP_ACCESS_CHAIN = 65;
    private static final int OP_IN_BOUNDS_ACCESS_CHAIN = 66;
    private static final int OP_DECORATE = 71;
    private static final int OP_COPY_OBJECT = 83;
    private static final int OP_SAMPLED_IMAGE = 86;
    private static final int OP_IMAGE_SAMPLE_IMPLICIT_LOD = 87;
    private static final int OP_IMAGE_SAMPLE_EXPLICIT_LOD = 88;
    private static final int OP_IMAGE_SAMPLE_DREF_IMPLICIT_LOD = 89;
    private static final int OP_IMAGE_SAMPLE_DREF_EXPLICIT_LOD = 90;
    private static final int OP_IMAGE = 100;

    // SPIR-V decorations
    private static final int DECORATION_BINDING = 33;
    private static final int DECORATION_DESCRIPTOR_SET = 34;

    // SPIR-V Image Operands bitmask
    private static final int IMAGE_OPERAND_BIAS = 0x1;
    private static final int IMAGE_OPERAND_LOD = 0x2;
    private static final int IMAGE_OPERAND_GRAD = 0x4;
    private static final int IMAGE_OPERAND_MIN_LOD = 0x80;
    private static final int DISALLOWED_OPERANDS_MASK =
            IMAGE_OPERAND_BIAS | IMAGE_OPERAND_LOD | IMAGE_OPERAND_GRAD | IMAGE_OPERAND_MIN_LOD;

    private SpirvExplicitLodZeroPass() {
    }

    /**
     * Rewrites eligible implicit-LOD image sample instructions on {@code singleMipBindings}
     * (in descriptor set 0) to explicit-LOD {@code 0.0f}.
     *
     * @param words             SPIR-V module words
     * @param singleMipBindings set-0 descriptor bindings whose targets have {@code mipLevels == 1}
     * @return the rewritten SPIR-V module words, or {@code words} unchanged when no rewrite applies
     */
    public static int[] rewrite(int[] words, Set<Integer> singleMipBindings) {
        if (words == null || words.length < 5 || words[0] != SPIRV_MAGIC
                || singleMipBindings == null || singleMipBindings.isEmpty()) {
            return words;
        }

        Map<Integer, Integer> varToBinding = new HashMap<>();
        Map<Integer, Integer> varToSet = new HashMap<>();
        int float32TypeId = 0;
        int float32TypeEnd = -1;
        int firstFunctionOffset = -1;

        // Pass 1a: collect decorations, float32 type, and first OpFunction offset.
        int i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (wc <= 0 || i + wc > words.length) {
                return words;
            }
            if (op == OP_DECORATE && wc >= 4) {
                int target = words[i + 1];
                int decoration = words[i + 2];
                if (decoration == DECORATION_BINDING) {
                    varToBinding.put(target, words[i + 3]);
                } else if (decoration == DECORATION_DESCRIPTOR_SET) {
                    varToSet.put(target, words[i + 3]);
                }
            } else if (op == OP_TYPE_FLOAT && wc == 3 && words[i + 2] == 32 && float32TypeId == 0) {
                float32TypeId = words[i + 1];
                float32TypeEnd = i + wc;
            } else if (op == OP_FUNCTION && firstFunctionOffset < 0) {
                firstFunctionOffset = i;
            }
            i += wc;
        }

        // Seed binding map with set-0 variables whose binding is in singleMipBindings.
        Map<Integer, Integer> idToBinding = new HashMap<>();
        for (Map.Entry<Integer, Integer> entry : varToBinding.entrySet()) {
            int varId = entry.getKey();
            int binding = entry.getValue();
            int set = varToSet.getOrDefault(varId, 0);
            if (set == 0 && singleMipBindings.contains(binding)) {
                idToBinding.put(varId, binding);
            }
        }
        if (idToBinding.isEmpty()) {
            return words;
        }

        // Pass 1b: find an existing float32 0.0 constant (if any) and propagate bindings.
        int floatZeroId = 0;
        boolean changed = true;
        for (int iter = 0; iter < 8 && changed; iter++) {
            changed = false;
            i = 5;
            while (i < words.length) {
                int wc = (words[i] >>> 16) & 0xFFFF;
                int op = words[i] & 0xFFFF;
                if (iter == 0 && float32TypeId != 0 && floatZeroId == 0) {
                    if (op == OP_CONSTANT && wc == 4
                            && words[i + 1] == float32TypeId && words[i + 3] == 0) {
                        floatZeroId = words[i + 2];
                    } else if (op == OP_CONSTANT_NULL && wc == 3
                            && words[i + 1] == float32TypeId) {
                        floatZeroId = words[i + 2];
                    }
                }
                if ((op == OP_LOAD || op == OP_ACCESS_CHAIN || op == OP_IN_BOUNDS_ACCESS_CHAIN
                        || op == OP_COPY_OBJECT || op == OP_IMAGE) && wc >= 4) {
                    Integer b = idToBinding.get(words[i + 3]);
                    if (b != null && !idToBinding.containsKey(words[i + 2])) {
                        idToBinding.put(words[i + 2], b);
                        changed = true;
                    }
                } else if (op == OP_SAMPLED_IMAGE && wc >= 5) {
                    Integer b = idToBinding.get(words[i + 3]);
                    if (b != null && !idToBinding.containsKey(words[i + 2])) {
                        idToBinding.put(words[i + 2], b);
                        changed = true;
                    }
                }
                i += wc;
            }
        }

        // Pass 2: count rewritable instructions and calculate extra words needed.
        int extraWords = 0;
        int rewriteCount = 0;
        i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            int added = extraWordsForRewrite(words, i, wc, op, idToBinding);
            if (added > 0) {
                extraWords += added;
                rewriteCount++;
            }
            i += wc;
        }
        if (rewriteCount == 0) {
            return words;
        }

        // Allocate float32 type / 0.0f constant if not already present.
        int bound = words[3];
        boolean insertFloatType = false;
        boolean insertFloatZero = false;
        int insertPos = -1;
        if (floatZeroId == 0) {
            if (float32TypeId == 0) {
                float32TypeId = bound++;
                floatZeroId = bound++;
                insertFloatType = true;
                insertFloatZero = true;
                insertPos = firstFunctionOffset >= 5 ? firstFunctionOffset : words.length;
                extraWords += 3 + 4;
            } else {
                floatZeroId = bound++;
                insertFloatZero = true;
                insertPos = float32TypeEnd;
                extraWords += 4;
            }
        }

        // Pass 3: emit rewritten SPIR-V module.
        int[] out = new int[words.length + extraWords];
        System.arraycopy(words, 0, out, 0, 5);
        out[3] = bound;
        int dst = 5;
        i = 5;
        while (i < words.length) {
            if (i == insertPos) {
                if (insertFloatType) {
                    out[dst++] = (3 << 16) | OP_TYPE_FLOAT;
                    out[dst++] = float32TypeId;
                    out[dst++] = 32;
                }
                if (insertFloatZero) {
                    out[dst++] = (4 << 16) | OP_CONSTANT;
                    out[dst++] = float32TypeId;
                    out[dst++] = floatZeroId;
                    out[dst++] = 0; // +0.0f IEEE 754 bit pattern
                }
            }
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            int added = extraWordsForRewrite(words, i, wc, op, idToBinding);
            if (added > 0) {
                int newOp = (op == OP_IMAGE_SAMPLE_IMPLICIT_LOD)
                        ? OP_IMAGE_SAMPLE_EXPLICIT_LOD
                        : OP_IMAGE_SAMPLE_DREF_EXPLICIT_LOD;
                int imgOpOffset = (op == OP_IMAGE_SAMPLE_IMPLICIT_LOD) ? 5 : 6;
                int newWc = wc + added;
                out[dst++] = (newWc << 16) | newOp;
                for (int k = 1; k < imgOpOffset; k++) {
                    out[dst++] = words[i + k];
                }
                if (wc == imgOpOffset) {
                    // No Image Operands word previously: emit Lod (0x2) + floatZeroId.
                    out[dst++] = IMAGE_OPERAND_LOD;
                    out[dst++] = floatZeroId;
                } else {
                    // Existing Image Operands word (with Bias=0): set Lod (0x2) and insert
                    // floatZeroId immediately after the mask (bit 1 is lowest active bit).
                    int oldMask = words[i + imgOpOffset];
                    out[dst++] = oldMask | IMAGE_OPERAND_LOD;
                    out[dst++] = floatZeroId;
                    for (int k = imgOpOffset + 1; k < wc; k++) {
                        out[dst++] = words[i + k];
                    }
                }
            } else {
                System.arraycopy(words, i, out, dst, wc);
                dst += wc;
            }
            i += wc;
        }
        if (insertPos == words.length) {
            if (insertFloatType) {
                out[dst++] = (3 << 16) | OP_TYPE_FLOAT;
                out[dst++] = float32TypeId;
                out[dst++] = 32;
            }
            if (insertFloatZero) {
                out[dst++] = (4 << 16) | OP_CONSTANT;
                out[dst++] = float32TypeId;
                out[dst++] = floatZeroId;
                out[dst++] = 0;
            }
        }
        return out;
    }

    private static int extraWordsForRewrite(int[] words, int i, int wc, int op,
                                            Map<Integer, Integer> idToBinding) {
        int imgOpOffset;
        if (op == OP_IMAGE_SAMPLE_IMPLICIT_LOD) {
            imgOpOffset = 5;
        } else if (op == OP_IMAGE_SAMPLE_DREF_IMPLICIT_LOD) {
            imgOpOffset = 6;
        } else {
            return 0;
        }
        if (wc < imgOpOffset || !idToBinding.containsKey(words[i + 3])) {
            return 0;
        }
        if (wc == imgOpOffset) {
            return 2; // adds ImageOperands mask + floatZeroId
        }
        int mask = words[i + imgOpOffset];
        if ((mask & DISALLOWED_OPERANDS_MASK) != 0) {
            return 0;
        }
        return 1; // sets Lod bit in existing mask and inserts floatZeroId
    }
}
