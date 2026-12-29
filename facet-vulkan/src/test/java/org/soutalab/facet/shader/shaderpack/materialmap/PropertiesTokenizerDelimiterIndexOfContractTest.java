package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Second-round seat 139: the simple tokenizer's delimiter branch
 * tested every character of every token looking for the delimiter.
 * It now jumps straight to each delimiter with {@code indexOf}. The
 * ruling is unchanged: literal-delimiter segments with ASCII
 * whitespace trimmed from their edges (control and Unicode pads
 * stay), empty segments dropped, and the whitespace-delimiter
 * branch untouched.
 */
class PropertiesTokenizerDelimiterIndexOfContractTest {

	@Test
	void delimitedTokensTrimAsciiEdgesOnly() {
		assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:sand"),
				PropertiesTokenizer.tokenizeValues(
						"minecraft:stone,minecraft:dirt,minecraft:sand", ','));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues(" minecraft:stone ,\tminecraft:dirt\t", ','));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues(",minecraft:stone,,minecraft:dirt,", ','));
		assertEquals(List.of("\u001Cminecraft:stone", "minecraft:dirt\u001F"),
				PropertiesTokenizer.tokenizeValues("\u001Cminecraft:stone,minecraft:dirt\u001F", ','));
		assertEquals(List.of("\u2003minecraft:stone", "\u2003"),
				PropertiesTokenizer.tokenizeValues("\u2003minecraft:stone,\u2003", ','));
		assertEquals(List.of(), PropertiesTokenizer.tokenizeValues(" , ,\t", ','));
		assertEquals(List.of(), PropertiesTokenizer.tokenizeValues("", ','));
		assertEquals(List.of("stone"), PropertiesTokenizer.tokenizeValues("stone", ','));
	}

	@Test
	void regexMetacharDelimitersStayLiteral() {
		assertEquals(List.of("a", "b.c", "d"),
				PropertiesTokenizer.tokenizeValues("a|b.c|d", '|'));
		assertEquals(List.of("a", "b", "c"),
				PropertiesTokenizer.tokenizeValues("a.b..c.", '.'));
		assertEquals(List.of("a+b"), PropertiesTokenizer.tokenizeValues("a+b", '*'));
	}

	@Test
	void whitespaceBranchUnchanged() {
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("  minecraft:stone\t\r\nminecraft:dirt  ", ' '));
		assertEquals(List.of("minecraft:stone\u2003minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("minecraft:stone\u2003minecraft:dirt", ' '));
	}

	@Test
	void delimiterSearchJumpsWithIndexOf() throws IOException {
		// Structural pin, labelled as such: the search shape is not
		// observable through the tokens, only through the scan. The
		// delimiter branch must jump with indexOf and must not
		// return to testing every character.
		String source = Files.readString(findRepoFile(
				"facet-vulkan/src/main/java/org/soutalab/facet/shader/"
						+ "shaderpack/materialmap/PropertiesTokenizer.java"))
				.replace("\r\n", "\n");
		int scanStart = source.indexOf("private static List<String> tokenizeSimple");
		int scanEnd = source.indexOf("\n\t}\n", scanStart);
		assertTrue(scanStart >= 0 && scanEnd > scanStart,
				"tokenizeSimple scan must exist");
		String scan = source.substring(scanStart, scanEnd);
		assertTrue(scan.contains("input.indexOf(delimiter, segmentStart)"),
				"the delimiter branch must jump to each delimiter");
		assertTrue(!scan.contains("input.charAt(i) == delimiter"),
				"no per-character delimiter test in the simple scan");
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
