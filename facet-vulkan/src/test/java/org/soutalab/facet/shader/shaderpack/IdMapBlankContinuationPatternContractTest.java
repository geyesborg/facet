package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

/**
 * Perf seat 415 (under #1822): {@code IdMap.collapseBlankContinuations}
 * still ran both blank-continuation patterns' {@code replaceAll} over the
 * whole properties text on every load that had a blank continuation
 * (block/item/entity per pack load): a Matcher and the regex engine per
 * pass, even though the compiles were already hoisted and the absent
 * case already scanned in place. Both passes are now scanned in place in
 * the same order (before-key first, then the rest) and both pattern
 * fields are removed. Every case pins the exact old rulings: a blank run
 * reaching the next {@code key=} line ends the continuation there, a
 * blank run reaching branch text collapses to one space so the branch
 * stays in the value, and a continuation with no blank run (or a CRLF
 * one) is untouched.
 */
class IdMapBlankContinuationPatternContractTest {

    @Test
    void blankRunBeforeNextKeyEndsContinuationThere() {
        assertEquals("block.100 = minecraft:fern \nblock.101 = minecraft:stone\n",
                IdMap.collapseBlankContinuations(
                        "block.100 = minecraft:fern \\\n\nblock.101 = minecraft:stone\n"));
        assertEquals("a = x \n  block.100-x_y   = stone\n",
                IdMap.collapseBlankContinuations(
                        "a = x \\\n  \n\t\n  block.100-x_y   = stone\n"),
                "indented keys with dots, dashes and underscores still end it, indent kept");
    }

    @Test
    void blankRunBeforeBranchTextCollapsesToOneSpace() {
        assertEquals("block.10001 = fern  short_grass\n",
                IdMap.collapseBlankContinuations(
                        "block.10001 = fern \\\n\nshort_grass\n"));
        assertEquals("a = x  branch\nb = y\n",
                IdMap.collapseBlankContinuations("a = x \\\n \nbranch\nb = y\n"));
        assertEquals("a = x  ",
                IdMap.collapseBlankContinuations("a = x \\\n\n"),
                "a blank run at end of file still collapses");
    }

    @Test
    void noBlankRunIsUntouched() {
        assertEquals("a = x \\\nb = y\n",
                IdMap.collapseBlankContinuations("a = x \\\nb = y\n"),
                "a continuation straight into the next line is not this collapse");
        assertEquals("a = x \\\r\n\r\nb = y\r\n",
                IdMap.collapseBlankContinuations("a = x \\\r\n\r\nb = y\r\n"),
                "CRLF continuations never matched the LF patterns");
        assertEquals("a = x\n\nb = y\n",
                IdMap.collapseBlankContinuations("a = x\n\nb = y\n"));
        String once = IdMap.collapseBlankContinuations("a = x \\\n\nbranch\n");
        assertEquals(once, IdMap.collapseBlankContinuations("a = x \\\n\nbranch\n"),
                "repeats on the shared patterns answer identically");
    }

    @Test
    void scanKeepsTheOldPatternRulings() {
        assertEquals(" key = v\n",
                IdMap.collapseBlankContinuations("\\\n\\\n\nkey = v\n"),
                "a blank continuation formed by the first pass still collapses in the second");
        assertEquals("a = x  \u00A0\nb = y\n",
                IdMap.collapseBlankContinuations("a = x \\\n\n\u00A0\nb = y\n"),
                "a non-breaking space line is branch text, not a blank line");
        assertEquals("a = x    ",
                IdMap.collapseBlankContinuations("a = x \\\n\n  "),
                "trailing spaces with no line feed are not part of the blank run");
        assertEquals("a = x \nkey\r= v\n",
                IdMap.collapseBlankContinuations("a = x \\\n\nkey\r= v\n"),
                "whitespace between key and equals still ends the continuation");
        assertEquals("a = x  k\u00E9y = v\n",
                IdMap.collapseBlankContinuations("a = x \\\n\nk\u00E9y = v\n"),
                "a non-ASCII letter is not a key character, so it stays branch text");
        assertEquals("a = x \nkey = v\n",
                IdMap.collapseBlankContinuations("a = x \\\n\u000B\n\f\nkey = v\n"),
                "vertical-tab and form-feed lines still count as blank");
        assertEquals("a = x \\\nkey = v\n",
                IdMap.collapseBlankContinuations("a = x \\\\\n\nkey = v\n"),
                "only the second of two backslashes starts the continuation");
    }

    @Test
    void loadPropertiesKeepsBranchAndNextKey(@TempDir Path tempDir) throws IOException {
        // Integration smoke only: a literal blank line in the file is eaten
        // by PropertiesPreprocessor before the collapse runs, so the
        // blank-run-before-next-key ruling is pinned at the collapse level
        // above, not through loadProperties.
        Files.writeString(tempDir.resolve("block.properties"),
                "block.100 = minecraft:fern \\\n\nminecraft:short_grass\n"
                        + "block.101 = minecraft:stone\n"
                        + "block.102 = minecraft:dirt\n",
                StandardCharsets.ISO_8859_1);
        ShaderPackOptions options =
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        Properties properties = IdMap.loadProperties(tempDir, "block.properties", options,
                List.of(new StringPair("MC_VERSION", "11202"))).orElseThrow();
        assertTrue(properties.getProperty("block.100").contains("minecraft:fern")
                        && properties.getProperty("block.100").contains("minecraft:short_grass"),
                "the branch after the blank run stays in the value");
        assertEquals("minecraft:stone", properties.getProperty("block.101").strip());
        assertEquals("minecraft:dirt", properties.getProperty("block.102").strip(),
                "the following keys still parse as their own entries");
    }
}
