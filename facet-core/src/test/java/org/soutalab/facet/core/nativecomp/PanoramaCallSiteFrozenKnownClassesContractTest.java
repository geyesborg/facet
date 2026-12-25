package org.soutalab.facet.core.nativecomp;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The known custom-menu table decides foreign-menu recognition for every
 * later call, so it is frozen: a holder must not be able to rewrite, null
 * or drop an entry and change which menus decline to capture. Contents and
 * probe order are the exact names the array carried.
 */
class PanoramaCallSiteFrozenKnownClassesContractTest {

    @Test
    void knownClassesAreExactAndInProbeOrder() {
        assertEquals(List.of(
                        "lumien.custommainmenu.gui.GuiCustomMainMenu",
                        "lumien.custommainmenu.CustomMainMenu",
                        "keksuccino.fancymenu.menu.fancy.MenuCustomization",
                        "keksuccino.fancymenu.FancyMenu"),
                PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES);
    }

    @Test
    void knownClassesRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES.set(0, "some.Other"));
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES.add("some.Other"));
        assertThrows(UnsupportedOperationException.class,
                () -> PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES::clear);
    }

    @Test
    void detectionAnswersAreUnchanged() {
        for (String known : PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES) {
            assertTrue(PanoramaCallSite.anyForeignMenuLoaded(
                    Set.of("some.Other", known),
                    PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES));
        }
        assertFalse(PanoramaCallSite.anyForeignMenuLoaded(
                Set.of("some.Other"), PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES));
        assertFalse(PanoramaCallSite.anyForeignMenuLoaded(
                null, PanoramaCallSite.KNOWN_CUSTOM_MENU_CLASSES));
        assertFalse(PanoramaCallSite.anyForeignMenuLoaded(Set.of("some.Other"), null));
    }
}
