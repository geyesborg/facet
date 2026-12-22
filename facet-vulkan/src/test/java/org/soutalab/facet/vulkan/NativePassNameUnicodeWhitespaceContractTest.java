package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativePassRegistry.NativePassSpec;
import org.soutalab.facet.vulkan.NativePassRegistry.PassStage;
import org.soutalab.facet.vulkan.NativePassRegistry.PassState;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Name whitespace is ASCII: a Unicode-whitespace/FS-GS-RS-US-only stage,
 * pass or target name is a literal name, not a blank one. Only an
 * ASCII-blank name is blank; {@code String.isBlank} also reads the
 * Unicode/control forms as blank, so such a stage was reported blank
 * instead of invalid and such a pass/target name was refused as blank
 * instead of keeping its literal name (which then misses its lookup).
 */
class NativePassNameUnicodeWhitespaceContractTest {

    private static NativePassSpec spec(String name, String input, String output) {
        return new NativePassSpec(name, "void main() {}", "void main() {}",
                List.of(input), output, PassState.opaqueFullscreen(), PassStage.BEFORE_PRESENT);
    }

    @Test
    void unicodeWhitespaceOnlyNamesAreLiteralNotBlank() {
        IllegalArgumentException stage = assertThrows(IllegalArgumentException.class,
                () -> PassStage.parse("\u2003"));
        assertTrue(stage.getMessage().startsWith("invalid pass stage:"),
                "an em-space-only stage is invalid, not blank: " + stage.getMessage());
        IllegalArgumentException control = assertThrows(IllegalArgumentException.class,
                () -> PassStage.parse("\u001c"));
        assertTrue(control.getMessage().startsWith("invalid pass stage:"),
                "an FS-only stage is invalid, not blank: " + control.getMessage());

        assertEquals("\u2003", spec("\u2003", "scene_a", "scene_b").name());
        assertEquals("\u001f", spec("pass", "\u001f", "scene_b").inputTargets().get(0));
        assertEquals("\u2003", spec("pass", "scene_a", "\u2003").outputTarget());
    }

    @Test
    void asciiBlankAndCanonicalNamesAreUnchanged() {
        assertEquals(PassStage.BEFORE_PRESENT, PassStage.parse(" BEFORE_PRESENT "));
        IllegalArgumentException blank = assertThrows(IllegalArgumentException.class,
                () -> PassStage.parse(" \t\u000b\f"));
        assertEquals("pass stage must not be blank", blank.getMessage());
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse(null));
        assertThrows(IllegalArgumentException.class, () -> PassStage.parse("NOT_A_STAGE"));

        assertEquals("pass", spec("pass", "scene_a", "scene_b").name());
        assertThrows(IllegalArgumentException.class, () -> spec("  ", "scene_a", "scene_b"));
        assertThrows(IllegalArgumentException.class, () -> spec("pass", "\t", "scene_b"));
        assertThrows(IllegalArgumentException.class, () -> spec("pass", "scene_a", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new NativePassSpec("pass", "\u2003", "void main() {}",
                        List.of("scene_a"), "scene_b", PassState.opaqueFullscreen(),
                        PassStage.BEFORE_PRESENT),
                "a Unicode-whitespace-only GLSL body keeps the blank seat");
    }
}
