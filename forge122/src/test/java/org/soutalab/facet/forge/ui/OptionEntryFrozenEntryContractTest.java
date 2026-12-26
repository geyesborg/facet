package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.facet.forge.ui.OptionEntry.CycleOption;
import org.soutalab.facet.forge.ui.OptionEntry.OptionGroup;
import org.soutalab.facet.forge.ui.OptionEntry.OptionPage;
import org.soutalab.facet.forge.ui.OptionEntry.ToggleOption;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The settings screen freezes its cycle values, option groups and pages into
 * immutable tables at construction. A null table or element must be refused by
 * name there, not die as an unnamed NPE inside {@code List.copyOf}; empty
 * group/page tables and a null group title stay legal.
 */
class OptionEntryFrozenEntryContractTest {

    private static ToggleOption toggle() {
        AtomicBoolean backing = new AtomicBoolean(true);
        return new ToggleOption("test.toggle", "test.tooltip", ConfigTarget.FACET,
                EnumSet.noneOf(OptionFlag.class), backing::get, backing::set);
    }

    @Test
    void nullTablesAreRefusedByName() {
        NullPointerException group = assertThrows(NullPointerException.class,
                () -> new OptionGroup("test.group", null));
        assertEquals("options", group.getMessage());
        NullPointerException page = assertThrows(NullPointerException.class,
                () -> new OptionPage("test", "test.page", null));
        assertEquals("groups", page.getMessage());
    }

    @Test
    void nullElementsAreRefusedByName() {
        AtomicReference<String> backing = new AtomicReference<>("a");
        NullPointerException values = assertThrows(NullPointerException.class,
                () -> new CycleOption<>("test.cycle", "test.tooltip", ConfigTarget.FACET,
                        EnumSet.noneOf(OptionFlag.class), Arrays.asList("a", null),
                        label -> label, backing::get, backing::set));
        assertEquals("values[1]", values.getMessage());
        NullPointerException options = assertThrows(NullPointerException.class,
                () -> new OptionGroup("test.group", Arrays.asList(toggle(), null)));
        assertEquals("options[1]", options.getMessage());
        NullPointerException groups = assertThrows(NullPointerException.class,
                () -> new OptionPage("test", "test.page",
                        Arrays.asList(new OptionGroup(null, List.of()), null)));
        assertEquals("groups[1]", groups.getMessage());
    }

    @Test
    void ordinaryAndEmptyTablesStayLegalAndFrozen() {
        OptionGroup empty = new OptionGroup(null, List.of());
        assertEquals("", empty.getTitle());
        assertTrue(empty.getOptions().isEmpty());
        OptionPage page = new OptionPage("test", "test.page", List.of(empty));
        assertEquals(List.of(empty), page.getGroups());
        assertThrows(UnsupportedOperationException.class,
                () -> page.getGroups().add(empty));
        assertTrue(new OptionPage("empty", "test.page", List.of()).getGroups().isEmpty());
    }
}
