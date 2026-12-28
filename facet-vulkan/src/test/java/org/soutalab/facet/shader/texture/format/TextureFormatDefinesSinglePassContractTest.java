package org.soutalab.facet.shader.texture.format;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 489 under #1822: {@code getDefines} built the bare define
 * from an upper-cased copy of the name, a hyphen-replaced copy of
 * that, and a concatenation, and the version define from two more
 * replace copies. The defines are now built in one pass each. Which
 * defines a format publishes is unchanged, including the Unicode
 * upper-case rulings a non-ASCII name keeps whole.
 */
class TextureFormatDefinesSinglePassContractTest {

    private static TextureFormat format(String name, String version) {
        return new TextureFormat() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String version() {
                return version;
            }
        };
    }

    @Test
    void labPbrDefinesKeepTheirNames() {
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_LAB_PBR",
                        "MC_TEXTURE_FORMAT_LAB_PBR_1_3"),
                new TextureFormat.LabPBR("lab-pbr", "1.3").getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT_LAB_PBR"),
                new TextureFormat.LabPBR("lab-pbr", null).getDefines());
    }

    @Test
    void asciiNameFoldsLettersAndHyphensOnly() {
        // Dots, digits, underscores and already-upper letters pass
        // through verbatim; only a-z and hyphens move.
        assertEquals(List.of("MC_TEXTURE_FORMAT_A_B.C_D2_E"),
                format("a-b.c-D2_e", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT_"),
                format("", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT____"),
                format("---", null).getDefines());
    }

    @Test
    void versionFoldsDotsAndHyphensOnly() {
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_LAB_PBR",
                        "MC_TEXTURE_FORMAT_LAB_PBR_1_3_beta_2"),
                format("lab-pbr", "1.3-beta.2").getDefines());
        // An empty version is still a version: trailing underscore.
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_X", "MC_TEXTURE_FORMAT_X_"),
                format("x", "").getDefines());
        // Case in the version is not folded, and a non-ASCII version
        // character is verbatim.
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_X", "MC_TEXTURE_FORMAT_X_Beta_\u00df"),
                format("x", "Beta.\u00df").getDefines());
    }

    @Test
    void nonAsciiNameKeepsUnicodeUpperCaseRuling() {
        // Sharp s expands, the Kelvin sign stays itself (only
        // toLowerCase folds it to k), dotless i and combining dot
        // keep their toUpperCase rulings: the single ASCII pass
        // must not flatten any of these.
        assertEquals(List.of("MC_TEXTURE_FORMAT_SS"),
                format("\u00df", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT_\u212a"),
                format("\u212a", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT_I_S"),
                format("\u0131-s", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT_I\u0307"),
                format("i\u0307", null).getDefines());
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_LAB_SS", "MC_TEXTURE_FORMAT_LAB_SS_1_0"),
                format("lab-\u00df", "1.0").getDefines());
    }
}
