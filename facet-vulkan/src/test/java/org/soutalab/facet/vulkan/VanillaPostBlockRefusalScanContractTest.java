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
 * Perf seat 66 (#1822): {@code blockRefusal} runs per post pass per frame, and used to pay
 * two defensive array clones plus a fresh {@code HashSet} (allocation and hashing) to
 * validate a layout of single-digit members. It now reads the spec's package-private
 * read-only views and answers duplicate/missing membership by scanning the supplied
 * names when the layout is at most 16 wide, keeping the set for wider layouts.
 * <p>
 * The contract pinned here is exactness, not speed: every verdict string - accept,
 * first unknown/drifted/duplicate member, first missing member in declaration order,
 * missing layout - must match the old clone-and-set logic member for member, including
 * layouts wider than the scan bound, and the public accessors must keep cloning so the
 * view cannot be reached (or written) from outside the package.
 */
class VanillaPostBlockRefusalScanContractTest {

    private static final String[] MEMBERS = {"ProjMat", "InSize", "OutSize", "Time", "InverseAmount"};
    private static final int[] OFFSETS = {0, 64, 72, 80, 84};

    /** The invert fragment block, read the way {@link PostChainBlockLayoutTest} reads it. */
    private static VanillaPostExecutor.SpirvBlock block() throws Exception {
        String resource = "/org/soutalab/facet/vulkan/spirv/post_invert.frag.spv";
        try (InputStream stream = VanillaPostBlockRefusalScanContractTest.class.getResourceAsStream(resource)) {
            assertNotNull(stream, resource + " is not on the test classpath; the shader build did not run");
            ByteBuffer code = ByteBuffer.wrap(stream.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
            return VanillaPostExecutor.SpirvBlock.read("post_invert.frag", code);
        }
    }

    private static VanillaPostPassSpec spec(String[] names, int[] offsets) {
        return new VanillaPostPassSpec("invert", 1, 8, 8, 2, 8, 8, true, false,
                new int[0], new int[0], new int[0], new float[22], 88, names, offsets, 0, 0, 0, 0);
    }

    /** The pre-seat logic verbatim: defensive clones plus a HashSet, as the verdict model. */
    private static String oldBlockRefusal(VanillaPostPassSpec spec, VanillaPostExecutor.SpirvBlock block) {
        int bytes = spec.pushBytes();
        if (bytes < block.bytes || (bytes % Float.BYTES) != 0 || bytes / Float.BYTES > spec.uniformWordCount()) {
            return "invalid block size for " + spec.program() + " (" + bytes + " bytes)";
        }
        String[] names = spec.blockNames();
        int[] offsets = spec.blockOffsets();
        if (names == null || offsets == null || names.length != offsets.length) return "missing block layout";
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
    void viewsAreTheSpecsOwnArraysAndPublicAccessorsStillClone() {
        VanillaPostPassSpec spec = spec(MEMBERS.clone(), OFFSETS.clone());
        assertSame(spec.blockNamesView(), spec.blockNamesView(), "the view is the stored array, not a copy");
        assertSame(spec.blockOffsetsView(), spec.blockOffsetsView());
        assertNotSame(spec.blockNamesView(), spec.blockNames(), "the public accessor still clones");
        assertNotSame(spec.blockOffsetsView(), spec.blockOffsets());
        assertArrayEquals(MEMBERS, spec.blockNamesView());
        assertArrayEquals(OFFSETS, spec.blockOffsetsView());
        VanillaPostPassSpec nullLayout = spec(null, null);
        assertNull(nullLayout.blockNamesView());
        assertNull(nullLayout.blockOffsetsView());
    }

    @Test
    void exactVerdictsForTheNamedShapes() throws Exception {
        var block = block();
        assertNull(VanillaPostExecutor.blockRefusal(spec(MEMBERS.clone(), OFFSETS.clone()), block));
        // Duplicate of a valid member refuses at the second occurrence, expected offset named.
        assertEquals("block member ProjMat at 0 expected 0", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "InSize", "OutSize", "Time", "ProjMat"},
                        new int[] {0, 64, 72, 80, 0}), block));
        // Unknown and null members refuse with no expected offset.
        assertEquals("block member Nope at 84 expected null", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "InSize", "OutSize", "Time", "Nope"}, OFFSETS.clone()), block));
        assertEquals("block member null at 84 expected null", VanillaPostExecutor.blockRefusal(
                spec(new String[] {"ProjMat", "InSize", "OutSize", "Time", null}, OFFSETS.clone()), block));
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
        assertEquals("missing block layout",
                VanillaPostExecutor.blockRefusal(spec(null, OFFSETS.clone()), block));
        assertEquals("missing block layout",
                VanillaPostExecutor.blockRefusal(spec(MEMBERS.clone(), new int[] {0, 64}), block));
        assertEquals("missing block member " + block.offsets.keySet().iterator().next(),
                VanillaPostExecutor.blockRefusal(spec(new String[0], new int[0]), block));
    }

    @Test
    void seededLayoutsMatchTheOldLogicVerdictForVerdict() throws Exception {
        var block = block();
        String[] pool = {"ProjMat", "InSize", "OutSize", "Time", "InverseAmount", "Nope", null, "projmat"};
        Random random = new Random(0x1822_66L);
        for (int trial = 0; trial < 2000; trial++) {
            // Widths straddle the 16-member scan bound so both branches face the model.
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
