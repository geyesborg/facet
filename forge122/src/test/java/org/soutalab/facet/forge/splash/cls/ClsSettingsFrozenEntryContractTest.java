package org.soutalab.facet.forge.splash.cls;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * parse() only ever freezes a non-null root, a frozen random list
 * capped at 128 non-empty entries, and an fps clamped to 2..300.
 * Direct construction froze the rest unchecked: a null root died
 * unnamed in the loader, a retained random list could be rewritten
 * after the settings froze, and fps 0 divided by zero in the splash
 * interval. The record now refuses each by name where it freezes.
 * The shapes parse() itself produces stay legal, including an empty
 * root (the loader reads it as a missing screen) and a random entry
 * whose Unicode pad the ASCII strip keeps.
 */
class ClsSettingsFrozenEntryContractTest {

    @Test
    void nullRootAndRandomRefusedByName() {
        assertEquals("root", assertThrows(NullPointerException.class,
                () -> new ClsSettings(true, null, List.of(), 75)).getMessage());
        assertEquals("random", assertThrows(NullPointerException.class,
                () -> new ClsSettings(true, "sample/default", null, 75)).getMessage());
    }

    @Test
    void fpsOutsideTheClampRefusedByName() {
        for (int fps : new int[] {0, 1, -75, 301}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> new ClsSettings(true, "sample/default", List.of(), fps));
            assertTrue(e.getMessage().contains("fps"), e.getMessage());
        }
        assertEquals(2, new ClsSettings(true, "sample/default", List.of(), 2).fps());
        assertEquals(300, new ClsSettings(true, "sample/default", List.of(), 300).fps());
    }

    @Test
    void randomPastTheCapOrWithAnEmptyEntryRefusedByName() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 129; i++) {
            many.add("entry" + i);
        }
        IllegalArgumentException cap = assertThrows(IllegalArgumentException.class,
                () -> new ClsSettings(true, "builtin/random", many, 75));
        assertTrue(cap.getMessage().contains("random"), cap.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new ClsSettings(true, "builtin/random",
                        java.util.Arrays.asList("alpha", null), 75));
        assertThrows(IllegalArgumentException.class,
                () -> new ClsSettings(true, "builtin/random", List.of("alpha", ""), 75));
    }

    @Test
    void randomListIsFrozenAtConstruction() {
        List<String> random = new ArrayList<>(List.of("alpha"));
        ClsSettings settings = new ClsSettings(true, "builtin/random", random, 75);
        random.add("beta");
        assertEquals(List.of("alpha"), settings.random());
        assertThrows(UnsupportedOperationException.class,
                () -> settings.random().add("beta"));
    }

    @Test
    void parseShapesStayLegal() {
        assertEquals("", ClsSettings.parse("S:screen_config=").root());
        assertEquals(List.of("\u2003beta"),
                ClsSettings.parse("S:random_configs <\n\u2003beta\n>\n").random());
        ClsSettings defaults = ClsSettings.parse("");
        assertEquals("sample/default", defaults.root());
        assertEquals(75, defaults.fps());
        assertTrue(defaults.random().isEmpty());
    }
}
