package org.soutalab.facet.vulkan;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Second-round perf fix for seat 66 (#1822): {@code blockRefusal} runs per post pass
 * per frame and used to pay a map probe per supplied name, a quadratic duplicate scan,
 * and a missing scan per declared member. It now makes one pass over the supplied
 * names against the block's precomputed member arrays, with a seen-mask carrying
 * duplicate and missing membership; a block wider than the mask keeps the old
 * scans/set.
 * <p>
 * The contract pinned here is exactness, not speed: the precomputed arrays must mirror
 * the declared members in declaration order, and every verdict string - accept, first
 * unknown/drifted/duplicate member, first missing member in declaration order - must
 * match the old probe-and-scan logic member for member, including null and lookalike
 * names. Behaviour is unchanged, so the verdict cases pin the mask pass against the
 * old ruling; the array assertions are the part the old shape cannot pass.
 */
class VanillaPostBlockRefusalMaskContractTest {

    private static final String[] MEMBERS = {"ProjMat", "InSize", "OutSize", "Time", "InverseAmount"};
    private static final int[] OFFSETS = {0, 64, 72, 80, 84};

    /** The invert fragment block, read the way {@link PostChainBlockLayoutTest} reads it. */
    private static VanillaPostExecutor.SpirvBlock block() throws Exception {
        String resource = "/org/soutalab/facet/vulkan/spirv/post_invert.frag.spv";
        try (InputStream stream = VanillaPostBlockRefusalMaskContractTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, resource + " is not on the test classpath; the shader build did not run");
            ByteBuffer code = ByteBuffer.wrap(stream.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
            return VanillaPostExecutor.SpirvBlock.read("post_invert.frag", code);
        }
    }

    private static VanillaPostPassSpec spec(String[] names, int[] offsets) {
        return new VanillaPostPassSpec("invert", 1, 8, 8, 2, 8, 8, true, false,
                new int[0], new int[0], new int[0], new float[22], 88, names, offsets, 0, 0, 0, 0);
    }

    /** The pre-fix logic verbatim: map probe, duplicate scan, missing scan (set when wide). */
    private static String oldBlockRefusal(VanillaPostPassSpec spec, VanillaPostExecutor.SpirvBlock block) {
        int bytes = spec.pushBytes();
        if (bytes < block.bytes || (bytes % Float.BYTES) != 0 || bytes / Float.BYTES > spec.uniformWordCount()) {
            return "invalid block size for " + spec.program() + " (" + bytes + " bytes)";
        }
        String[] names = spec.blockNamesView();
        int[] offsets = spec.blockOffsetsView();
        if (names == null || offsets == null || names.length != offsets.length) return "missing block layout";
        if (names.length <= 16) {
            for (int i = 0; i < names.length; i++) {
                Integer expected = block.offsets.get(names[i]);
                boolean duplicate = false;
                for (int j = 0; j < i; j++) {
                    if (names[i] == names[j] || (names[i] != null && names[i].equals(names[j]))) {
                        duplicate = true;
                        break;
                    }
                }
                if (expected == null || expected != offsets[i] || duplicate) {
                    return "block member " + names[i] + " at " + offsets[i] + " expected " + expected;
                }
            }
            for (String name : block.offsets.keySet()) {
                boolean found = false;
                for (String suppliedName : names) {
                    if (name == suppliedName || (name != null && name.equals(suppliedName))) {
                        found = true;
                        break;
                    }
                }
                if (!found) return "missing block member " + name;
            }
            return null;
        }
        Set<String> supplied = new HashSet<>();
        for (int i = 0; i < names.length; i++) {
            Integer expected = block.offsets.get(names[i]);
            if (expected == null || expected != offsets[i] || !supplied.add(names[i])) {
                return "block member " + names[i] + " at " + offsets[i] + " expected " + expected;
            }
        }
        for (String name : block.offsets.keySet()) {
            if (!supplied.contains(name)) return "missing block member " + name;
        }
        return null;
    }

    @Test
    void memberArraysMirrorTheDeclaredBlockInOrder() throws Exception {
        var block = block();
        assertEquals(block.offsets.size(), block.memberNames.length);
        assertEquals(block.offsets.size(), block.memberOffsets.length);
        int member = 0;
        for (var entry : block.offsets.entrySet()) {
            assertEquals(entry.getKey(), block.memberNames[member], "member " + member);
            assertEquals(entry.getValue().intValue(), block.memberOffsets[member], "member " + member);
            member++;
        }
        // The invert block's declared members, pinned independently of the map
        // (as a set with their offsets; declaration order itself is the map's).
        String[] sortedNames = block.memberNames.clone();
        java.util.Arrays.sort(sortedNames);
        String[] expectedNames = MEMBERS.clone();
        java.util.Arrays.sort(expectedNames);
        assertArrayEquals(expectedNames, sortedNames);
        for (int i = 0; i < MEMBERS.length; i++) {
            int at = java.util.Arrays.asList(block.memberNames).indexOf(MEMBERS[i]);
            assertEquals(OFFSETS[i], block.memberOffsets[at], MEMBERS[i]);
        }
    }

    @Test
    void exactVerdictsForTheNamedShapes() throws Exception {
        var block = block();
        assertNull(VanillaPostExecutor.blockRefusal(spec(MEMBERS.clone(), OFFSETS.clone()), block));
        // Supplied order does not matter; the mask answers membership either way.
        assertNull(VanillaPostExecutor.blockRefusal(spec(
                new String[] {"InverseAmount", "Time", "OutSize", "InSize", "ProjMat"},
                new int[] {84, 80, 72, 64, 0}), block));
        // Duplicate of a valid member refuses at the second occurrence, expected offset named.
        assertEquals("block member ProjMat at 0 expected 0", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "InSize", "OutSize", "Time", "ProjMat"},
                        new int[] {0, 64, 72, 80, 0}), block));
        // Unknown, null, and lookalike members refuse with no expected offset.
        assertEquals("block member Nope at 84 expected null", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "InSize", "OutSize", "Time", "Nope"}, OFFSETS.clone()), block));
        assertEquals("block member null at 84 expected null", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "InSize", "OutSize", "Time", null}, OFFSETS.clone()), block));
        assertEquals("block member projmat at 0 expected null", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"projmat"}, new int[] {0}), block));
        // A drifted first occurrence refuses there, before any later duplicate is reached.
        assertEquals("block member ProjMat at 4 expected 0", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "ProjMat"}, new int[] {4, 0}), block));
        // Missing members refuse in declaration order, not supplied order: the first
        // declared member the spec did not supply is the one named.
        String firstMissing = block.offsets.keySet().stream()
                .filter(name -> !name.equals("InverseAmount") && !name.equals("ProjMat"))
                .findFirst().orElseThrow();
        assertEquals("missing block member " + firstMissing, VanillaPostExecutor.blockRefusal(
                spec(new String[] {"InverseAmount", "ProjMat"}, new int[] {84, 0}), block));
        assertEquals("missing block member " + block.offsets.keySet().iterator().next(),
                VanillaPostExecutor.blockRefusal(spec(new String[0], new int[0]), block));
    }

    @Test
    void seededLayoutsMatchTheOldLogicVerdictForVerdict() throws Exception {
        var block = block();
        String[] pool = {"ProjMat", "InSize", "OutSize", "Time", "InverseAmount", "Nope", null,
                "projmat", "Kelvin\u212A", "dotted\u0130", "Time "};
        Random random = new Random(0x1822_66L);
        for (int trial = 0; trial < 20000; trial++) {
            // Widths straddle the old 16-member scan bound so both old branches face the model.
            int width = random.nextInt(22);
            List<String> names = new ArrayList<>(width);
            int[] offsets = new int[width];
            for (int i = 0; i < width; i++) {
                String name = pool[random.nextInt(pool.length)];
                names.add(name);
                Integer declared = name == null ? null : block.offsets.get(name);
                offsets[i] = declared != null && random.nextInt(4) != 0
                        ? declared : random.nextInt(24) * 4;
            }
            VanillaPostPassSpec spec = spec(names.toArray(new String[0]), offsets);
            assertEquals(oldBlockRefusal(spec, block), VanillaPostExecutor.blockRefusal(spec, block),
                    "trial " + trial + " names=" + names);
        }
    }
}
