package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Second-round seat 152: the allowed-values bracket scan collected
 * its handful of values into an {@code ArrayList} and then copied
 * them out with {@code toArray} for every string option at pack
 * load. The scan now fills a small growing array directly, starting
 * lazily at the first value so an empty bracket allocates only the
 * empty result. Which values a bracket declares is unchanged:
 * maximal non-whitespace runs over the ASCII whitespace set, in
 * order, with no empties.
 */
class StringOptionBracketValuesArrayContractTest {

    private static List<String> allowed(String comment, String defaultValue) {
        return StringOption.create(OptionType.DEFINE, "QUALITY", comment, defaultValue)
                .getAllowedValues();
    }

    @Test
    void bracketValuesKeepOrderAcrossGrowth() {
        assertEquals(List.of("fast", "fancy", "fabulous"),
                allowed("Quality [fast fancy fabulous]", "fast"));
        // Exactly the initial capacity, one past it, and well past
        // the first doubling all keep every value in order.
        assertEquals(List.of("a", "b", "c", "d"),
                allowed("[a b c d]", "a"));
        assertEquals(List.of("a", "b", "c", "d", "e"),
                allowed("[a b c d e]", "a"));
        assertEquals(List.of("a", "b", "c", "d", "e", "f", "g", "h", "i"),
                allowed("[a b c d e f g h i]", "a"));
        assertEquals(List.of("only"), allowed("[only]", "only"));
    }

    @Test
    void emptyBracketDeclaresNoValues() {
        assertEquals(List.of("1"), allowed("[]", "1"));
        assertEquals(List.of("1"), allowed("[\t \n]", "1"),
                "an all-whitespace bracket leaves only the default");
    }

    @Test
    void separatorsAndUnicodeRulingsUnchanged() {
        assertEquals(List.of("LOW", "HIGH"),
                allowed("Quality [\t LOW\r\n\tHIGH \f]", "LOW"));
        assertEquals(List.of("LOW\u2003HIGH", "MED"),
                allowed("[LOW\u2003HIGH MED]", "MED"),
                "an em space is not ASCII whitespace, so it does not separate");
        assertEquals(List.of("A\u001CB", "C"),
                allowed("[A\u001CB C]", "C"),
                "a control at or below space is not a separator");
    }

    @Test
    void valuesAreCollectedWithoutAListCopy() throws IOException {
        // Structural pin, labelled as such: the collection shape is
        // not observable through the declared values, only through
        // the scan. The array must start lazily at the first value
        // and no ArrayList/toArray copy may return.
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/shader/"
                        + "shaderpack/option/StringOption.java"))
                .replace("\r\n", "\n");
        int scanStart = source.indexOf("private static String[] bracketValues");
        int scanEnd = source.indexOf("\n\t}\n", scanStart);
        assertTrue(scanStart >= 0 && scanEnd > scanStart,
                "bracketValues scan must exist");
        String scan = source.substring(scanStart, scanEnd);
        assertTrue(scan.contains("String[] values = null;"),
                "the values array must start lazily at the first value");
        assertTrue(!scan.contains("new java.util.ArrayList")
                        && !scan.contains(".toArray("),
                "no list collection or toArray copy in the bracket scan");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative
                + " from " + Paths.get("").toAbsolutePath());
    }
}
