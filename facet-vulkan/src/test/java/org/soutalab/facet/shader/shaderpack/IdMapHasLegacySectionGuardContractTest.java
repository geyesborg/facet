package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link IdMap#hasLegacySection(String)} after the literal
 * {@code MC_VERSION} guard was put in front of the legacy-directive regex:
 * a block.properties that never mentions the literal skips the multiline
 * scan of the whole file, and when the literal is present the pattern
 * still rules exactly as before (legacy 108xx-112xx directives only).
 */
class IdMapHasLegacySectionGuardContractTest {

    @Test
    void absentOrLiteralFreeInputIsNotLegacy() {
        assertFalse(IdMap.hasLegacySection(null));
        assertFalse(IdMap.hasLegacySection(""));
        assertFalse(IdMap.hasLegacySection("block.1=minecraft:stone\nblock.2=minecraft:dirt\n"));
        // Near-miss spellings never satisfied the pattern either.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSON >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if mc_version >= 10800\n"));
    }

    @Test
    void legacyDirectivesStillDetected() {
        assertTrue(IdMap.hasLegacySection("#if MC_VERSION >= 10800\nblock.1=minecraft:tallgrass\n"));
        assertTrue(IdMap.hasLegacySection("#elif MC_VERSION >= 11202\n"));
        assertTrue(IdMap.hasLegacySection("  # ifdef MC_VERSION 10900\n"));
        assertTrue(IdMap.hasLegacySection(
                "block.1=minecraft:stone\n#if MC_VERSION >= 11300\nblock.2=minecraft:grass\n"
                        + "#elif MC_VERSION >= 10800\nblock.2=minecraft:tallgrass\n#endif\n"));
    }

    @Test
    void literalPresentButPatternDoesNotRuleLegacy() {
        // Modern-only version gate: literal present, regex still says no.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >= 11300\nblock.1=minecraft:grass\n#endif\n"));
        // The literal alone, or glued to a longer word, is not a directive.
        assertFalse(IdMap.hasLegacySection("MC_VERSION\n"));
        assertFalse(IdMap.hasLegacySection("#if MC_VERSIONX >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#if XMC_VERSION >= 10800\n"));
        // Not at line start, and a non-legacy directive kind.
        assertFalse(IdMap.hasLegacySection("block.1=x #if MC_VERSION >= 10800\n"));
        assertFalse(IdMap.hasLegacySection("#else MC_VERSION 10800\n"));
        // Legacy number on a different line than the directive.
        assertFalse(IdMap.hasLegacySection("#if MC_VERSION >=\n10800\n"));
    }
}
