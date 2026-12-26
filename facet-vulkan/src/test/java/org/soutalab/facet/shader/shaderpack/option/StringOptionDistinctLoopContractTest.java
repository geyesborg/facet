package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * A repeated bracket value traps menu cycling, which advances via
 * indexOf(current), so create() dedupes preserving first-seen order.
 * That dedupe is a plain loop, not a stream distinct per string option
 * at pack load; a slider bracket keeps its repeats, whose three tokens
 * sliderRange() reads back.
 */
class StringOptionDistinctLoopContractTest {

    private static List<String> allowed(String comment, String defaultValue) {
        return StringOption.create(OptionType.DEFINE, "QUALITY", comment, defaultValue)
                .getAllowedValues();
    }

    @Test
    void duplicatesCollapseInFirstSeenOrder() {
        assertEquals(List.of("1", "2"), allowed("[1 1 2]", "1"));
        assertEquals(List.of("LOW", "HIGH", "MED"), allowed("[LOW HIGH LOW MED HIGH]", "LOW"),
                "first-seen order is the menu order, repeats drop where they recur");
        assertEquals(List.of("A"), allowed("[A A A]", "A"));
    }

    @Test
    void sliderBracketKeepsItsRepeats() {
        assertEquals(List.of("1", "3", "1", "2"), allowed("[1 3 1]", "2"),
                "a valid [min max step] bracket can repeat a token and is not deduped");
    }

    @Test
    void defaultOutsideBracketAppendedOnce() {
        assertEquals(List.of("1", "2"), allowed("[1 1]", "2"));
        assertEquals(List.of("2"), allowed("[]", "2"));
        assertEquals(List.of("2", "1"), allowed("[2 1 2]", "1"),
                "a default already in the bracket is not appended again");
    }

    @Test
    void matchesOriginalStreamDistinctOverRandomizedBrackets() {
        String[] pool = {"LOW", "MED", "HIGH", "ULTRA", "OFF", "ON"};
        Random random = new Random(319);
        for (int trial = 0; trial < 500; trial++) {
            int count = random.nextInt(9);
            String[] values = new String[count];
            for (int i = 0; i < count; i++) {
                values[i] = pool[random.nextInt(pool.length)];
            }
            String defaultValue = pool[random.nextInt(pool.length)];
            List<String> expected = new ArrayList<>(
                    Arrays.stream(values).distinct().toList());
            if (!expected.contains(defaultValue)) {
                expected.add(defaultValue);
            }
            assertEquals(expected,
                    allowed("[" + String.join(" ", values) + "]", defaultValue),
                    "trial " + trial + " values " + Arrays.toString(values));
        }
    }
}
