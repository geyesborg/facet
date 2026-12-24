package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * ModuleInfo's struct-member tables are deep copies: the compact constructor
 * used to {@code Map.copyOf} only the outer map, leaving each inner
 * per-struct map a mutable alias of the source (and writable through the
 * record accessor), and discarding the order reflect recorded.
 */
class SpirvReflectionMemberMapsContractTest {

    private static SpirvReflection.ModuleInfo info(
            Map<Integer, Map<Integer, String>> names,
            Map<Integer, Map<Integer, Integer>> offsets) {
        return new SpirvReflection.ModuleInfo(
                List.of(), List.of(), List.of(), null, names, offsets);
    }

    @Test
    void builtOrderAndValuesSurviveTheCopy() {
        Map<Integer, String> forty = new LinkedHashMap<>();
        forty.put(2, "third");
        forty.put(0, "first");
        forty.put(1, "second");
        Map<Integer, Map<Integer, String>> names = new LinkedHashMap<>();
        names.put(40, forty);
        names.put(7, Map.of(0, "only"));
        names.put(99, Map.of());
        Map<Integer, Integer> fortyOffsets = new LinkedHashMap<>();
        fortyOffsets.put(2, 32);
        fortyOffsets.put(0, 0);
        fortyOffsets.put(1, 16);
        Map<Integer, Map<Integer, Integer>> offsets = new LinkedHashMap<>();
        offsets.put(40, fortyOffsets);
        offsets.put(7, Map.of(0, 64));

        SpirvReflection.ModuleInfo info = info(names, offsets);

        assertEquals(List.of(40, 7, 99), new ArrayList<>(info.structMemberNames().keySet()));
        assertEquals(List.of(2, 0, 1),
                new ArrayList<>(info.structMemberNames().get(40).keySet()));
        assertEquals(List.of(40, 7), new ArrayList<>(info.structMemberOffsets().keySet()));
        assertEquals(List.of(2, 0, 1),
                new ArrayList<>(info.structMemberOffsets().get(40).keySet()));
        assertEquals("first", info.memberName(40, 0));
        assertEquals("second", info.memberName(40, 1));
        assertEquals("third", info.memberName(40, 2));
        assertEquals("only", info.memberName(7, 0));
        assertNull(info.memberName(40, 3));
        assertNull(info.memberName(1234, 0));
        assertEquals(0, info.memberOffset(40, 0));
        assertEquals(16, info.memberOffset(40, 1));
        assertEquals(32, info.memberOffset(40, 2));
        assertEquals(64, info.memberOffset(7, 0));
        assertEquals(-1, info.memberOffset(40, 3));
        assertEquals(-1, info.memberOffset(1234, 0));
    }

    @Test
    void sourceMutationAfterConstructionDoesNotReachTheRecord() {
        Map<Integer, String> forty = new LinkedHashMap<>(Map.of(0, "first", 1, "second"));
        Map<Integer, Map<Integer, String>> names = new LinkedHashMap<>();
        names.put(40, forty);
        Map<Integer, Integer> fortyOffsets = new LinkedHashMap<>(Map.of(0, 0, 1, 16));
        Map<Integer, Map<Integer, Integer>> offsets = new LinkedHashMap<>();
        offsets.put(40, fortyOffsets);

        SpirvReflection.ModuleInfo info = info(names, offsets);
        forty.put(0, "rewritten");
        forty.put(2, "added");
        names.put(7, Map.of(0, "late"));
        fortyOffsets.put(1, 999);
        offsets.remove(40);

        assertEquals("first", info.memberName(40, 0));
        assertNull(info.memberName(40, 2));
        assertNull(info.memberName(7, 0));
        assertEquals(16, info.memberOffset(40, 1));
        assertEquals(List.of(40), new ArrayList<>(info.structMemberNames().keySet()));
        assertEquals(List.of(40), new ArrayList<>(info.structMemberOffsets().keySet()));
    }

    @Test
    void accessorMapsRefuseWritesAtBothLevels() {
        SpirvReflection.ModuleInfo info = info(
                Map.of(40, Map.of(0, "first")), Map.of(40, Map.of(0, 0)));

        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberNames().put(7, Map.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberNames().get(40).put(1, "second"));
        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberNames().get(40).remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberOffsets().put(7, Map.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberOffsets().get(40).put(1, 16));
        assertEquals("first", info.memberName(40, 0));
        assertEquals(0, info.memberOffset(40, 0));
    }

    @Test
    void nullRefusalsMatchMapCopyOfAndEmptyStaysEmpty() {
        Map<Integer, Map<Integer, String>> nullKey = new LinkedHashMap<>();
        nullKey.put(null, Map.of());
        assertThrows(NullPointerException.class, () -> info(nullKey, Map.of()));
        Map<Integer, Map<Integer, String>> nullInner = new LinkedHashMap<>();
        nullInner.put(40, null);
        assertThrows(NullPointerException.class, () -> info(nullInner, Map.of()));
        Map<Integer, Map<Integer, Integer>> nullOffsetInner = new LinkedHashMap<>();
        nullOffsetInner.put(40, null);
        assertThrows(NullPointerException.class, () -> info(Map.of(), nullOffsetInner));
        assertThrows(NullPointerException.class, () -> info(null, Map.of()));
        assertThrows(NullPointerException.class, () -> info(Map.of(), null));

        SpirvReflection.ModuleInfo empty = info(Map.of(), Map.of());
        assertEquals(List.of(), new ArrayList<>(empty.structMemberNames().keySet()));
        assertEquals(List.of(), new ArrayList<>(empty.structMemberOffsets().keySet()));
        assertNull(empty.memberName(40, 0));
        assertEquals(-1, empty.memberOffset(40, 0));
        assertThrows(UnsupportedOperationException.class,
                () -> empty.structMemberNames().put(40, Map.of()));
    }

    @Test
    void reflectRecordsModuleOrderAndSealsTheInnerMaps() {
        List<Integer> words = new ArrayList<>(List.of(0x07230203, 0x00010300, 0, 1000, 0));
        memberName(words, 40, 1, "bb");
        memberName(words, 40, 0, "aa");
        memberName(words, 7, 0, "cc");
        memberOffset(words, 40, 1, 16);
        memberOffset(words, 40, 0, 0);

        SpirvReflection.ModuleInfo info = SpirvReflection.reflect(
                words.stream().mapToInt(Integer::intValue).toArray());

        assertEquals(List.of(40, 7), new ArrayList<>(info.structMemberNames().keySet()));
        assertEquals(List.of(1, 0),
                new ArrayList<>(info.structMemberNames().get(40).keySet()));
        assertEquals("aa", info.memberName(40, 0));
        assertEquals("bb", info.memberName(40, 1));
        assertEquals(List.of(1, 0),
                new ArrayList<>(info.structMemberOffsets().get(40).keySet()));
        assertEquals(0, info.memberOffset(40, 0));
        assertEquals(16, info.memberOffset(40, 1));
        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberNames().get(40).put(2, "dd"));
        assertThrows(UnsupportedOperationException.class,
                () -> info.structMemberOffsets().get(40).put(2, 32));
    }

    @Test
    void randomTablesCopyExactlyAndStayImmobile() {
        Random random = new Random(0x5EED_0212L);
        for (int trial = 0; trial < 2_000; trial++) {
            Map<Integer, Map<Integer, String>> names = new LinkedHashMap<>();
            Map<Integer, Map<Integer, Integer>> offsets = new LinkedHashMap<>();
            int structs = random.nextInt(6);
            for (int s = 0; s < structs; s++) {
                int struct = random.nextInt(1_000);
                Map<Integer, String> members = new LinkedHashMap<>();
                Map<Integer, Integer> memberOffsets = new LinkedHashMap<>();
                int count = random.nextInt(6);
                for (int m = 0; m < count; m++) {
                    int member = random.nextInt(20);
                    members.put(member, "s" + struct + "m" + member);
                    memberOffsets.put(member, member * 16);
                }
                names.put(struct, members);
                offsets.put(struct, memberOffsets);
            }
            List<Integer> nameOrder = new ArrayList<>(names.keySet());
            SpirvReflection.ModuleInfo info = info(names, offsets);
            for (Map<Integer, String> members : names.values()) {
                members.clear();
            }
            names.clear();
            offsets.clear();

            assertEquals(nameOrder, new ArrayList<>(info.structMemberNames().keySet()));
            assertEquals(nameOrder, new ArrayList<>(info.structMemberOffsets().keySet()));
            for (int struct : nameOrder) {
                for (Map.Entry<Integer, String> member
                        : info.structMemberNames().get(struct).entrySet()) {
                    assertEquals("s" + struct + "m" + member.getKey(), member.getValue());
                    assertEquals(member.getKey() * 16,
                            info.memberOffset(struct, member.getKey()));
                }
            }
        }
    }

    private static void memberName(List<Integer> words, int struct, int member, String name) {
        int packed = 0;
        for (int i = 0; i < name.length(); i++) {
            packed |= name.charAt(i) << (8 * i);
        }
        words.add((4 << 16) | 6); // OpMemberName, 3 operands
        words.add(struct);
        words.add(member);
        words.add(packed);
    }

    private static void memberOffset(List<Integer> words, int struct, int member, int offset) {
        words.add((5 << 16) | 72); // OpMemberDecorate, 4 operands
        words.add(struct);
        words.add(member);
        words.add(35); // Offset decoration
        words.add(offset);
    }
}
