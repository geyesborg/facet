package org.soutalab.facet.shader.texture.format;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 145 under #1822: {@code getDefines} built its two define
 * names with {@code replaceAll("-", "_")} and
 * {@code replaceAll("[.-]", "_")}, compiling both regexes (and a
 * matcher) on every call for what are plain character swaps. The
 * swaps are now {@code replace(char, char)}, so which defines a
 * format publishes is unchanged: hyphens fold in the name, dots and
 * hyphens fold in the version, and nothing else moves.
 */
class TextureFormatDefinesCharReplaceContractTest {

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
        // No version publishes only the bare format define.
        assertEquals(List.of("MC_TEXTURE_FORMAT_LAB_PBR"),
                new TextureFormat.LabPBR("lab-pbr", null).getDefines());
    }

    @Test
    void onlyHyphensFoldInTheName() {
        // Every hyphen folds, case folds first, and a dot in the name
        // is not a version separator: it stays a dot.
        assertEquals(List.of("MC_TEXTURE_FORMAT_A_B.C_D"),
                format("a-b.c-d", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT____"),
                format("---", null).getDefines());
        assertEquals(List.of("MC_TEXTURE_FORMAT_"),
                format("", null).getDefines());
    }

    @Test
    void dotsAndHyphensFoldInTheVersion() {
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_LAB_PBR",
                        "MC_TEXTURE_FORMAT_LAB_PBR_1_3_beta_2"),
                format("lab-pbr", "1.3-beta.2").getDefines());
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_X", "MC_TEXTURE_FORMAT_X_____"),
                format("x", "-.-.").getDefines());
        // An empty version is still a version: trailing underscore.
        assertEquals(
                List.of("MC_TEXTURE_FORMAT_X", "MC_TEXTURE_FORMAT_X_"),
                format("x", "").getDefines());
    }
}
