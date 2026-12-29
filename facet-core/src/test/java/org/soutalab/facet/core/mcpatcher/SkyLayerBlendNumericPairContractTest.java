package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code Blend.parse} runs for every sky layer on pack load. A blend
 * value that is not a named mode used to be cut into a field array of
 * substrings and each copy run through the plain-digits parser,
 * throwing and catching for every unknown or garbled spelling. The
 * numeric {@code <src> <dst>} form is now parsed on the trimmed
 * bounds themselves. Rulings are unchanged: exactly two plain-digit
 * fields separated by ASCII whitespace land (leading zeros included),
 * while signed, garbled, overflowing, missing or extra fields and
 * non-ASCII separators stay invalid through the existing handling.
 */
class SkyLayerBlendNumericPairContractTest {

    @Test
    void numericPairLandsWithAsciiSeparatorsAndLeadingZeros() {
        for (String spelling : List.of("770 771", " 770 771 ", "0770\t0771",
                "770\u000b771", "770\f771", "770\r\n771",
                "00000000000000000770 771", "32769 32772")) {
            List<String> warnings = new ArrayList<>();
            SkyLayer.Blend blend = SkyLayer.Blend.parse(
                    spelling, SkyLayer.Profile.MCPATCHER, warnings);
            assertEquals(SkyLayer.BlendMode.CUSTOM, blend.mode(), spelling);
            assertEquals(List.of(), warnings, spelling);
        }
        List<String> warnings = new ArrayList<>();
        SkyLayer.Blend blend = SkyLayer.Blend.parse(
                "0770 0771", SkyLayer.Profile.MCPATCHER, warnings);
        assertEquals(770, blend.srcFactor());
        assertEquals(771, blend.dstFactor());
    }

    @Test
    void numericPairKeepsDuplicateAndGatedRulingsInG5() {
        List<String> warnings = new ArrayList<>();
        assertEquals(SkyLayer.BlendMode.ALPHA,
                SkyLayer.Blend.parse("770 771", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(SkyLayer.BlendMode.REPLACE,
                SkyLayer.Blend.parse("1 0", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of(), warnings);

        assertEquals(SkyLayer.BlendMode.ADD,
                SkyLayer.Blend.parse("0 1", SkyLayer.Profile.OPTIFINE_G5, warnings).mode());
        assertEquals(List.of("blend=0 1 is a MCPatcher-only custom blend;"
                + " falling back to add in OPTIFINE_G5"), warnings);
    }

    @Test
    void garbledSignedOverflowingAndExtraFieldsStayInvalid() {
        for (String spelling : List.of("770", "770 771 772", "+770 771", "770 +771",
                "-0 1", "770 -0", "770.0 771", "770 771x", "x770 771", "770 x771",
                "2147483648 1", "770 99999999999999999999", "999 1", "770 776",
                "770\u00a0771", "770\u2003771", "alpha beta", "unknownblend")) {
            List<String> warnings = new ArrayList<>();
            assertNull(SkyLayer.Blend.parse(spelling, SkyLayer.Profile.MCPATCHER, warnings),
                    spelling);
            assertEquals(List.of(), warnings, spelling);

            SkyLayer.Blend blend = SkyLayer.Blend.parse(
                    spelling, SkyLayer.Profile.OPTIFINE_G5, warnings);
            assertEquals(SkyLayer.BlendMode.ADD, blend.mode(), spelling);
            assertEquals(List.of("unknown blend '" + spelling
                    + "'; falling back to add"), warnings, spelling);
        }
    }

    @Test
    void numericPairParsesBoundsInsteadOfCuttingFields() throws IOException {
        // Structural pin, labelled as such: the copy and exception
        // count is not observable through the parsed blend, only
        // through the scan. Blend.parse must not cut the value into
        // a field array or throw through the plain-digits parser.
        String source = Files.readString(findRepoFile(
                "facet-core/src/main/java/org/soutalab/facet/core/"
                        + "mcpatcher/SkyLayer.java"))
                .replace("\r\n", "\n");
        int start = source.indexOf("public static Blend parse(");
        int end = source.indexOf("private static BlendMode namedMode(", start);
        assertTrue(start >= 0 && end > start, "Blend.parse must exist");
        String parse = source.substring(start, end);
        assertTrue(parse.contains("numericPair(raw, start, end)"),
                "the numeric form must parse on the trimmed bounds");
        assertFalse(parse.contains("whitespaceFields(raw, start, end)"),
                "no field array of substring copies");
        assertFalse(parse.contains("parsePlainInt(parts["),
                "no throwing plain-digits parse of field copies");
    }

    private static Path findRepoFile(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get(relative);
    }
}
