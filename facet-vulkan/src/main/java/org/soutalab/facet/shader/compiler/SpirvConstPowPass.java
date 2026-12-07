/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SPIR-V algebraic strength-reduction pass that lowers {@code GLSL.std.450 Pow(x, c)}
 * with known exact constant exponents ({@code 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0, 0.5,
 * -0.5, 1.5, 2.5}, scalar or splat vector) into direct {@code OpFMul} / {@code Sqrt} /
 * {@code InverseSqrt} / {@code OpCopyObject} sequences.
 *
 * <p>Shader packs (BSL, Complementary, etc.) invoke {@code pow(x, 2.0)}, {@code pow(x, 4.0)},
 * {@code pow(x, 8.0)}, and {@code pow(x, 0.5)} heavily in lighting, specular, fog, water,
 * and tone-mapping passes. Replacing transcendental {@code exp2(y * log2(x))} with 1-3
 * multiplications or a single hardware {@code sqrt}/{@code rsqrt} cuts ALU/SFU latency on
 * every backend (Lavapipe LLVM, Intel Gen9.5 ANV, AMD RADV) and unlocks downstream FP16
 * lowering on the resulting {@code OpFMul} instructions.
 *
 * <p>Preserves the original result ID so no downstream operand or decoration requires
 * remapping, propagates {@code RelaxedPrecision} to newly minted temporaries, updates the
 * SPIR-V ID bound, and is strictly idempotent.
 */
public final class SpirvConstPowPass {

    private static final int SPIRV_MAGIC = 0x07230203;

    // SPIR-V opcodes
    private static final int OP_EXT_INST_IMPORT = 11;
    private static final int OP_EXT_INST = 12;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_CONSTANT = 43;
    private static final int OP_CONSTANT_COMPOSITE = 44;
    private static final int OP_FUNCTION = 54;
    private static final int OP_DECORATE = 71;
    private static final int OP_COMPOSITE_CONSTRUCT = 80;
    private static final int OP_COPY_OBJECT = 83;
    private static final int OP_FMUL = 133;

    // GLSL.std.450 extended instruction ordinals
    private static final int GLSL_POW = 26;
    private static final int GLSL_SQRT = 31;
    private static final int GLSL_INVERSE_SQRT = 32;

    // SPIR-V decorations
    private static final int DECORATION_RELAXED_PRECISION = 0;

    private SpirvConstPowPass() {
    }

    /** Result of running {@link #rewriteWithStats(int[])}. */
    public record Result(int[] words, int rewrittenCount) {
    }

    /** Rewrites eligible constant-exponent {@code Pow} instructions and returns the new SPIR-V words. */
    public static int[] rewrite(int[] words) {
        return rewriteWithStats(words).words();
    }

    /** Rewrites eligible constant-exponent {@code Pow} instructions and reports how many were lowered. */
    public static Result rewriteWithStats(int[] words) {
        if (words == null || words.length < 5 || words[0] != SPIRV_MAGIC) {
            return new Result(words, 0);
        }

        int glslExtId = 0;
        int float32TypeId = 0;
        Set<Integer> float32Types = new HashSet<>();
        Map<Integer, Float> uniformFloatConst = new HashMap<>();
        Set<Integer> relaxedIds = new HashSet<>();
        int lastDecorateEnd = -1;
        int firstTypeOrConstOffset = -1;

        // Pass 1: discover GLSL.std.450 set ID, FP32 scalar/vector types, uniform FP32 constants,
        // RelaxedPrecision decorations, and decoration insertion point.
        int i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (wc <= 0 || i + wc > words.length) {
                return new Result(words, 0);
            }
            if (op == OP_EXT_INST_IMPORT && wc >= 3 && glslExtId == 0) {
                if ("GLSL.std.450".equals(decodeLiteralString(words, i + 2, wc - 2))) {
                    glslExtId = words[i + 1];
                }
            } else if (op == OP_DECORATE && wc >= 3) {
                lastDecorateEnd = i + wc;
                if (words[i + 2] == DECORATION_RELAXED_PRECISION) {
                    relaxedIds.add(words[i + 1]);
                }
            } else if (op == OP_TYPE_FLOAT && wc == 3) {
                if (firstTypeOrConstOffset < 0) firstTypeOrConstOffset = i;
                if (words[i + 2] == 32) {
                    float32TypeId = words[i + 1];
                    float32Types.add(float32TypeId);
                }
            } else if (op == OP_TYPE_VECTOR && wc == 4) {
                if (firstTypeOrConstOffset < 0) firstTypeOrConstOffset = i;
                if (float32TypeId != 0 && words[i + 2] == float32TypeId) {
                    float32Types.add(words[i + 1]);
                }
            } else if (op == OP_CONSTANT && wc == 4 && words[i + 1] == float32TypeId && float32TypeId != 0) {
                if (firstTypeOrConstOffset < 0) firstTypeOrConstOffset = i;
                float v = Float.intBitsToFloat(words[i + 3]);
                if (!Float.isNaN(v)) {
                    uniformFloatConst.put(words[i + 2], v);
                }
            } else if ((op == OP_CONSTANT_COMPOSITE || op == OP_COMPOSITE_CONSTRUCT) && wc >= 4
                    && float32Types.contains(words[i + 1])) {
                if (op == OP_CONSTANT_COMPOSITE && firstTypeOrConstOffset < 0) {
                    firstTypeOrConstOffset = i;
                }
                Float first = uniformFloatConst.get(words[i + 3]);
                if (first != null) {
                    boolean allSame = true;
                    for (int k = 4; k < wc; k++) {
                        Float other = uniformFloatConst.get(words[i + k]);
                        if (other == null || Float.floatToRawIntBits(other) != Float.floatToRawIntBits(first)) {
                            allSame = false;
                            break;
                        }
                    }
                    if (allSame) {
                        uniformFloatConst.put(words[i + 2], first);
                    }
                }
            } else if (op == OP_FUNCTION && firstTypeOrConstOffset < 0) {
                firstTypeOrConstOffset = i;
            }
            i += wc;
        }

        if (glslExtId == 0 || float32Types.isEmpty() || uniformFloatConst.isEmpty()) {
            return new Result(words, 0);
        }

        // Pass 2: scan for rewritable Pow instructions and count new temporaries.
        int nextId = words[3];
        int rewritten = 0;
        List<Integer> newRelaxedTemps = new ArrayList<>();

        // First quick check: any eligible Pow at all?
        boolean anyMatch = false;
        i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (isEligiblePow(words, i, wc, op, glslExtId, float32Types, uniformFloatConst)) {
                anyMatch = true;
                break;
            }
            i += wc;
        }
        if (!anyMatch) {
            return new Result(words, 0);
        }

        // Build rewritten body first so we know every newly minted temporary ID needing RelaxedPrecision.
        int[] outBody = new int[words.length + 128];
        int outLen = 0;
        int insertDecorationsAt = -1;
        int decorTargetOffset = lastDecorateEnd > 0 ? lastDecorateEnd : firstTypeOrConstOffset;

        i = 5;
        while (i < words.length) {
            if (insertDecorationsAt < 0 && i == decorTargetOffset) {
                insertDecorationsAt = outLen;
            }
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (isEligiblePow(words, i, wc, op, glslExtId, float32Types, uniformFloatConst)) {
                int resType = words[i + 1];
                int resId = words[i + 2];
                int baseId = words[i + 5];
                float exp = uniformFloatConst.get(words[i + 6]);
                boolean relaxed = relaxedIds.contains(resId);

                outBody = ensureCapacity(outBody, outLen + 36);
                int prevNextId = nextId;
                int emitted = emitLoweredPow(outBody, outLen, resType, resId, glslExtId, baseId, exp, nextId);
                int usedTemps = countNewTemps(exp);
                if (relaxed && usedTemps > 0) {
                    for (int t = 0; t < usedTemps; t++) {
                        newRelaxedTemps.add(prevNextId + t);
                    }
                }
                nextId += usedTemps;
                outLen += emitted;
                rewritten++;
            } else {
                outBody = ensureCapacity(outBody, outLen + wc);
                System.arraycopy(words, i, outBody, outLen, wc);
                outLen += wc;
            }
            i += wc;
        }

        if (rewritten == 0) {
            return new Result(words, 0);
        }

        int decorWords = newRelaxedTemps.size() * 3;
        int[] result = new int[5 + outLen + decorWords];
        System.arraycopy(words, 0, result, 0, 5);
        result[3] = nextId;

        if (decorWords == 0 || insertDecorationsAt < 0) {
            System.arraycopy(outBody, 0, result, 5, outLen);
        } else {
            System.arraycopy(outBody, 0, result, 5, insertDecorationsAt);
            int pos = 5 + insertDecorationsAt;
            for (int tempId : newRelaxedTemps) {
                result[pos++] = (3 << 16) | OP_DECORATE;
                result[pos++] = tempId;
                result[pos++] = DECORATION_RELAXED_PRECISION;
            }
            System.arraycopy(outBody, insertDecorationsAt, result, pos, outLen - insertDecorationsAt);
        }
        return new Result(result, rewritten);
    }

    private static boolean isEligiblePow(int[] words, int i, int wc, int op, int glslExtId,
                                         Set<Integer> float32Types, Map<Integer, Float> uniformFloatConst) {
        if (op != OP_EXT_INST || wc != 7) {
            return false;
        }
        if (words[i + 3] != glslExtId || words[i + 4] != GLSL_POW) {
            return false;
        }
        if (!float32Types.contains(words[i + 1])) {
            return false;
        }
        Float exp = uniformFloatConst.get(words[i + 6]);
        return exp != null && isSupportedExponent(exp);
    }

    static boolean isSupportedExponent(float exp) {
        return exp == 1.0f || exp == 2.0f || exp == 3.0f || exp == 4.0f
                || exp == 5.0f || exp == 6.0f || exp == 8.0f
                || exp == 16.0f || exp == 32.0f || exp == 64.0f
                || exp == 0.25f || exp == 0.5f || exp == -0.5f || exp == 1.5f || exp == 2.5f;
    }

    private static int countNewTemps(float exp) {
        if (exp == 1.0f || exp == 2.0f || exp == 0.5f || exp == -0.5f) {
            return 0;
        }
        if (exp == 3.0f || exp == 4.0f || exp == 1.5f || exp == 0.25f) {
            return 1;
        }
        if (exp == 5.0f || exp == 6.0f || exp == 8.0f || exp == 2.5f) {
            return 2;
        }
        if (exp == 16.0f) {
            return 3;
        }
        if (exp == 32.0f) {
            return 4;
        }
        if (exp == 64.0f) {
            return 5;
        }
        return 0;
    }

    private static int emitLoweredPow(int[] out, int pos, int resType, int resId, int glslExtId,
                                      int baseId, float exp, int nextId) {
        int start = pos;
        if (exp == 1.0f) {
            out[pos++] = (4 << 16) | OP_COPY_OBJECT;
            out[pos++] = resType;
            out[pos++] = resId;
            out[pos++] = baseId;
        } else if (exp == 2.0f) {
            pos = emitFMul(out, pos, resType, resId, baseId, baseId);
        } else if (exp == 3.0f) {
            int t2 = nextId;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, resId, t2, baseId);
        } else if (exp == 4.0f) {
            int t2 = nextId;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, resId, t2, t2);
        } else if (exp == 5.0f) {
            int t2 = nextId;
            int t4 = nextId + 1;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, t4, t2, t2);
            pos = emitFMul(out, pos, resType, resId, t4, baseId);
        } else if (exp == 6.0f) {
            int t2 = nextId;
            int t4 = nextId + 1;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, t4, t2, t2);
            pos = emitFMul(out, pos, resType, resId, t4, t2);
        } else if (exp == 8.0f) {
            int t2 = nextId;
            int t4 = nextId + 1;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, t4, t2, t2);
            pos = emitFMul(out, pos, resType, resId, t4, t4);
        } else if (exp == 0.5f) {
            pos = emitUnaryExt(out, pos, resType, resId, glslExtId, GLSL_SQRT, baseId);
        } else if (exp == -0.5f) {
            pos = emitUnaryExt(out, pos, resType, resId, glslExtId, GLSL_INVERSE_SQRT, baseId);
        } else if (exp == 1.5f) {
            int s = nextId;
            pos = emitUnaryExt(out, pos, resType, s, glslExtId, GLSL_SQRT, baseId);
            pos = emitFMul(out, pos, resType, resId, baseId, s);
        } else if (exp == 2.5f) {
            int t2 = nextId;
            int s = nextId + 1;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitUnaryExt(out, pos, resType, s, glslExtId, GLSL_SQRT, baseId);
            pos = emitFMul(out, pos, resType, resId, t2, s);
        } else if (exp == 0.25f) {
            int s1 = nextId;
            pos = emitUnaryExt(out, pos, resType, s1, glslExtId, GLSL_SQRT, baseId);
            pos = emitUnaryExt(out, pos, resType, resId, glslExtId, GLSL_SQRT, s1);
        } else if (exp == 16.0f) {
            int t2 = nextId;
            int t4 = nextId + 1;
            int t8 = nextId + 2;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, t4, t2, t2);
            pos = emitFMul(out, pos, resType, t8, t4, t4);
            pos = emitFMul(out, pos, resType, resId, t8, t8);
        } else if (exp == 32.0f) {
            int t2 = nextId;
            int t4 = nextId + 1;
            int t8 = nextId + 2;
            int t16 = nextId + 3;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, t4, t2, t2);
            pos = emitFMul(out, pos, resType, t8, t4, t4);
            pos = emitFMul(out, pos, resType, t16, t8, t8);
            pos = emitFMul(out, pos, resType, resId, t16, t16);
        } else if (exp == 64.0f) {
            int t2 = nextId;
            int t4 = nextId + 1;
            int t8 = nextId + 2;
            int t16 = nextId + 3;
            int t32 = nextId + 4;
            pos = emitFMul(out, pos, resType, t2, baseId, baseId);
            pos = emitFMul(out, pos, resType, t4, t2, t2);
            pos = emitFMul(out, pos, resType, t8, t4, t4);
            pos = emitFMul(out, pos, resType, t16, t8, t8);
            pos = emitFMul(out, pos, resType, t32, t16, t16);
            pos = emitFMul(out, pos, resType, resId, t32, t32);
        }
        return pos - start;
    }

    private static int emitFMul(int[] out, int pos, int resType, int resId, int a, int b) {
        out[pos++] = (5 << 16) | OP_FMUL;
        out[pos++] = resType;
        out[pos++] = resId;
        out[pos++] = a;
        out[pos++] = b;
        return pos;
    }

    private static int emitUnaryExt(int[] out, int pos, int resType, int resId,
                                    int extSetId, int extOp, int arg) {
        out[pos++] = (6 << 16) | OP_EXT_INST;
        out[pos++] = resType;
        out[pos++] = resId;
        out[pos++] = extSetId;
        out[pos++] = extOp;
        out[pos++] = arg;
        return pos;
    }

    private static int[] ensureCapacity(int[] buf, int needed) {
        if (needed <= buf.length) {
            return buf;
        }
        int cap = Math.max(needed, buf.length << 1);
        int[] grown = new int[cap];
        System.arraycopy(buf, 0, grown, 0, buf.length);
        return grown;
    }

    private static String decodeLiteralString(int[] words, int offset, int wordCount) {
        byte[] bytes = new byte[wordCount * 4];
        int len = 0;
        for (int w = 0; w < wordCount; w++) {
            int val = words[offset + w];
            for (int b = 0; b < 4; b++) {
                byte ch = (byte) ((val >>> (b * 8)) & 0xFF);
                if (ch == 0) {
                    return new String(bytes, 0, len, StandardCharsets.UTF_8);
                }
                bytes[len++] = ch;
            }
        }
        return new String(bytes, 0, len, StandardCharsets.UTF_8);
    }
}
