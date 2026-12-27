package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.facet.forge.ui.OptionEntry.CycleOption;

import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A cycle finds its current value with {@code indexOf}, which answers the
 * first match. A repeated value therefore makes every entry after the repeat
 * unreachable by cycling, so the frozen table must refuse a repeat by name
 * at construction instead of silently stranding those choices.
 */
class CycleOptionDuplicateValueContractTest {

    private static CycleOption<String> cycle(AtomicReference<String> backing,
                                             List<String> values) {
        return new CycleOption<>("test.cycle", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class), values,
                label -> label, backing::get, backing::set);
    }

    @Test
    void repeatedValueIsRefusedByName() {
        AtomicReference<String> backing = new AtomicReference<>("a");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> cycle(backing, List.of("a", "b", "a", "c")));
        assertTrue(e.getMessage().contains("values[2] repeats values[0] (a)"),
                e.getMessage());
    }

    @Test
    void adjacentRepeatIsRefusedByName() {
        AtomicReference<String> backing = new AtomicReference<>("a");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> cycle(backing, List.of("a", "a")));
        assertTrue(e.getMessage().contains("values[1] repeats values[0] (a)"),
                e.getMessage());
    }

    @Test
    void distinctValuesCycleThroughEveryChoice() {
        AtomicReference<String> backing = new AtomicReference<>("a");
        CycleOption<String> cycle = cycle(backing, List.of("a", "b", "c"));
        cycle.cycle(1);
        assertEquals("b", cycle.getValue());
        cycle.cycle(1);
        assertEquals("c", cycle.getValue());
        cycle.cycle(1);
        assertEquals("a", cycle.getValue());
        cycle.cycle(-1);
        assertEquals("c", cycle.getValue());
    }

    @Test
    void singleValueStaysLegal() {
        AtomicReference<String> backing = new AtomicReference<>("a");
        CycleOption<String> cycle = cycle(backing, List.of("a"));
        cycle.cycle(1);
        assertEquals("a", cycle.getValue());
    }
}
