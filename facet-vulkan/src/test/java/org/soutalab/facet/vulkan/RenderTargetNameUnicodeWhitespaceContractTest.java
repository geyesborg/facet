package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.RenderTargetRegistry.NamedTargetSpec;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetClearPolicy;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetFormatClass;
import org.soutalab.facet.vulkan.RenderTargetRegistry.TargetSizing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Name whitespace is ASCII: a Unicode-whitespace/FS-GS-RS-US-only
 * named-target name is a literal name, not a blank one. Only an
 * ASCII-blank name is blank; {@code String.isBlank} also reads the
 * Unicode/control forms as blank, so such a name was refused as blank
 * instead of keeping its literal name (which then misses its lookup).
 */
class RenderTargetNameUnicodeWhitespaceContractTest {

    private static NamedTargetSpec spec(String name) {
        return NamedTargetSpec.color(name, TargetFormatClass.RGBA8_UNORM,
                TargetSizing.scaled(1.0f), TargetClearPolicy.CLEAR_EACH_FRAME);
    }

    @Test
    void unicodeWhitespaceOnlyNamesAreLiteralNotBlank() {
        assertEquals("\u2003", spec("\u2003").name());
        assertEquals("\u001c", spec("\u001c").name());
        assertEquals("\u001f", spec("\u001f").name());
    }

    @Test
    void asciiBlankAndCanonicalNamesAreUnchanged() {
        assertEquals("scene_a", spec("scene_a").name());
        assertEquals(" scene_a ", spec(" scene_a ").name());
        assertEquals("\u00a0", spec("\u00a0").name());
        assertThrows(IllegalArgumentException.class, () -> spec(null));
        assertThrows(IllegalArgumentException.class, () -> spec(""));
        assertThrows(IllegalArgumentException.class, () -> spec("  \t\u000b\f"));
    }
}
