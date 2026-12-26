package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the packed ID-operand range walk in
 * {@link SpirvPhiWebSplitPass}: the first-use scan and the replacement loop
 * visit exactly the SSA value ID operand words of every instruction shape --
 * never result types, result IDs, labels or literal constants that happen to
 * carry a replaced ID's number.
 */
class SpirvPhiWebSplitOperandRangeContractTest {

    private static void emit(List<Integer> w, int opcode, int... ops) {
        w.add(((1 + ops.length) << 16) | opcode);
        for (int op : ops) w.add(op);
    }

    // The synthetic late-Phi module shape from SpirvPhiWebSplitPassTest
    // (merge block Phis %22 float / %23 bool, gap, late uses), extended after
    // the late uses with one instruction of every operand shape, each naming
    // %22/%23 where an ID operand belongs and also where a label or literal
    // belongs, so a walk that visits the wrong words rewrites a word it must
    // leave alone.
    private static int[] module() {
        List<Integer> w = new ArrayList<>();
        w.add(0x07230203); // magic
        w.add(0x00010500); // SPIR-V 1.5
        w.add(0);          // generator
        w.add(60);         // bound
        w.add(0);          // schema

        emit(w, 15, 4, 1, 0x6E69616D, 0); // OpEntryPoint Fragment %1 "main"
        emit(w, 19, 2);          // %2 void
        emit(w, 33, 3, 2);       // %3 fn(void)
        emit(w, 20, 4);          // %4 bool
        emit(w, 21, 5, 32, 0);   // %5 uint32
        emit(w, 22, 6, 32);      // %6 float32
        emit(w, 32, 7, 2, 6);    // %7 ptr Uniform float32
        emit(w, 43, 5, 8, 0);    // %8 uint 0
        emit(w, 43, 5, 9, 1);    // %9 uint 1
        emit(w, 43, 6, 10, Float.floatToRawIntBits(1.0f));
        emit(w, 43, 6, 11, Float.floatToRawIntBits(2.0f));
        emit(w, 59, 7, 12, 2);   // %12 OpVariable Uniform

        emit(w, 54, 2, 1, 0, 3); // OpFunction
        emit(w, 248, 13);        // block 0
        emit(w, 61, 6, 14, 12);  // %14 = OpLoad %12
        emit(w, 180, 4, 15, 14, 10);
        emit(w, 247, 18, 0);
        emit(w, 250, 15, 16, 17);
        emit(w, 248, 16);        // block 1
        emit(w, 129, 6, 20, 14, 10);
        emit(w, 249, 18);
        emit(w, 248, 17);        // block 2
        emit(w, 133, 6, 21, 14, 11);
        emit(w, 249, 18);
        emit(w, 248, 18);        // merge block: %22 float Phi, %23 bool Phi
        emit(w, 245, 6, 22, 20, 16, 21, 17);
        emit(w, 245, 4, 23, 15, 16, 15, 17);
        emit(w, 129, 6, 24, 14, 10); // gap
        emit(w, 129, 6, 25, 24, 10);
        emit(w, 129, 6, 26, 25, 10);
        emit(w, 129, 6, 27, 26, 10);
        emit(w, 129, 6, 28, 22, 27); // late use of %22 (default shape)
        emit(w, 169, 6, 29, 23, 28, 10); // late use of %23 (default shape)
        // One instruction per remaining operand shape.
        emit(w, 62, 22, 23);             // OpStore: both words are IDs
        emit(w, 61, 6, 30, 22, 23);      // OpLoad: only the pointer word; trailing word stays
        emit(w, 81, 6, 31, 22, 23);      // OpCompositeExtract: composite ID, literal index stays
        emit(w, 82, 6, 32, 22, 23, 22);  // OpCompositeInsert: object + composite IDs, literal stays
        emit(w, 79, 6, 33, 22, 23, 22);  // OpVectorShuffle: both vector IDs, component literal stays
        emit(w, 12, 6, 34, 35, 36, 22, 23); // OpExtInst: operands after set/instruction words
        emit(w, 249, 38);                // OpBranch: label word is never an ID operand
        emit(w, 248, 38);                // filler block
        emit(w, 250, 23, 22, 39);        // OpBranchConditional: condition ID, label words stay
        emit(w, 248, 39);                // filler block
        emit(w, 251, 22, 40, 23, 41);    // OpSwitch: selector ID, default/literal/label words stay
        emit(w, 248, 40);                // Phi block, past the candidate scan
        emit(w, 245, 6, 37, 22, 22, 23, 17); // OpPhi: value IDs, parent label words stay
        emit(w, 129, 6, 42, 37, 10);
        emit(w, 254, 22);                // OpReturnValue: the value ID
        emit(w, 56);                     // OpFunctionEnd

        return w.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] instruction(int[] words, int opcode, int resultId) {
        int pos = 5;
        while (pos < words.length) {
            int wc = (words[pos] >>> 16) & 0xFFFF;
            int op = words[pos] & 0xFFFF;
            if (op == opcode && (resultId < 0 || (wc >= 3 && words[pos + 2] == resultId))) {
                int[] insn = new int[wc];
                System.arraycopy(words, pos, insn, 0, wc);
                return insn;
            }
            pos += wc;
        }
        throw new AssertionError("no instruction opcode " + opcode + " result " + resultId);
    }

    @Test
    void replacementVisitsExactlyTheIdOperandWordsOfEveryShape() {
        int[] words = module();
        int[] rewritten = SpirvPhiWebSplitPass.rewrite(words, 10, 2, 1, 1, 3);
        assertNotSame(words, rewritten, "expected the late-used Phi web to be split");

        // The split copies the late uses name.
        int floatCopy = instruction(rewritten, 129, 28)[3];
        int boolCopy = instruction(rewritten, 169, 29)[3];
        assertNotEquals(22, floatCopy, "late float use names the split copy");
        assertNotEquals(23, boolCopy, "late bool use names the split copy");

        int[] store = instruction(rewritten, 62, -1);
        assertEquals(floatCopy, store[1], "OpStore pointer word replaced");
        assertEquals(boolCopy, store[2], "OpStore object word replaced");

        int[] load = instruction(rewritten, 61, 30);
        assertEquals(floatCopy, load[3], "OpLoad pointer word replaced");
        assertEquals(23, load[4], "OpLoad trailing word is not an ID operand");

        int[] extract = instruction(rewritten, 81, 31);
        assertEquals(floatCopy, extract[3], "OpCompositeExtract composite word replaced");
        assertEquals(23, extract[4], "OpCompositeExtract literal index stays");

        int[] insert = instruction(rewritten, 82, 32);
        assertEquals(floatCopy, insert[3], "OpCompositeInsert object word replaced");
        assertEquals(boolCopy, insert[4], "OpCompositeInsert composite word replaced");
        assertEquals(22, insert[5], "OpCompositeInsert literal index stays");

        int[] shuffle = instruction(rewritten, 79, 33);
        assertEquals(floatCopy, shuffle[3], "OpVectorShuffle first vector word replaced");
        assertEquals(boolCopy, shuffle[4], "OpVectorShuffle second vector word replaced");
        assertEquals(22, shuffle[5], "OpVectorShuffle component literal stays");

        int[] extInst = instruction(rewritten, 12, 34);
        assertEquals(35, extInst[3], "OpExtInst set word stays");
        assertEquals(36, extInst[4], "OpExtInst instruction word stays");
        assertEquals(floatCopy, extInst[5], "OpExtInst first operand replaced");
        assertEquals(boolCopy, extInst[6], "OpExtInst second operand replaced");

        int[] branchConditional = instruction(rewritten, 250, -1);
        // The first OpBranchConditional is the entry block's, before the split;
        // find the filler block's by scanning for its label words.
        int pos = 5;
        boolean found = false;
        while (pos < rewritten.length) {
            int wc = (rewritten[pos] >>> 16) & 0xFFFF;
            if ((rewritten[pos] & 0xFFFF) == 250 && wc == 4 && rewritten[pos + 3] == 39) {
                branchConditional = new int[]{rewritten[pos], rewritten[pos + 1],
                        rewritten[pos + 2], rewritten[pos + 3]};
                found = true;
            }
            pos += wc;
        }
        assertTrue(found, "filler OpBranchConditional present");
        assertEquals(boolCopy, branchConditional[1], "OpBranchConditional condition replaced");
        assertEquals(22, branchConditional[2], "OpBranchConditional true label stays");
        assertEquals(39, branchConditional[3], "OpBranchConditional false label stays");

        int[] switchInsn = instruction(rewritten, 251, -1);
        assertEquals(floatCopy, switchInsn[1], "OpSwitch selector replaced");
        assertEquals(40, switchInsn[2], "OpSwitch default label stays");
        assertEquals(23, switchInsn[3], "OpSwitch literal stays");
        assertEquals(41, switchInsn[4], "OpSwitch case label stays");

        int[] phi = instruction(rewritten, 245, 37);
        assertEquals(floatCopy, phi[3], "OpPhi first value word replaced");
        assertEquals(22, phi[4], "OpPhi first parent label stays");
        assertEquals(boolCopy, phi[5], "OpPhi second value word replaced");
        assertEquals(17, phi[6], "OpPhi second parent label stays");

        int[] returnValue = instruction(rewritten, 254, -1);
        assertEquals(floatCopy, returnValue[1], "OpReturnValue value word replaced");
    }

    @Test
    void undersizedShapesPassThroughUntouched() {
        int[] words = module();
        // Below the module-size gate nothing is walked or rewritten at all.
        assertSame(words, SpirvPhiWebSplitPass.rewrite(words),
                "production gate returns the input as-is");
    }
}
