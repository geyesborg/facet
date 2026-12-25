package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The simple tokenizer (no quote, backslash or bracket in the value)
 * compiled a regex split per value: {@code \s+} for a whitespace
 * delimiter and {@code Pattern.quote(delimiter)} otherwise, then
 * filtered or ASCII-trimmed the parts. It now scans the same segments
 * in place. The ruling is unchanged: whitespace tokens are the maximal
 * non-ASCII-whitespace runs (a Unicode space stays inside its token),
 * delimited tokens are the literal-delimiter segments with ASCII
 * whitespace trimmed from their edges (control and Unicode pads stay),
 * and empty segments drop in both branches.
 */
class PropertiesTokenizerSimpleScanContractTest {

	@Test
	void whitespaceTokensAreAsciiRuns() {
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("  minecraft:stone\t\r\nminecraft:dirt  ", ' '));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("minecraft:stone\u000B\fminecraft:dirt", '\t'));
		assertEquals(List.of("minecraft:stone\u2003minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("minecraft:stone\u2003minecraft:dirt", ' '));
		assertEquals(List.of("minecraft:stone\u001Cminecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("minecraft:stone\u001Cminecraft:dirt", ' '));
		// A Unicode whitespace delimiter still splits on the ASCII set.
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues("minecraft:stone minecraft:dirt", '\u2003'));
		assertEquals(List.of(),
				PropertiesTokenizer.tokenizeValues(" \t\r\n", ' '));
		assertEquals(List.of(),
				PropertiesTokenizer.tokenizeValues("", ' '));
	}

	@Test
	void delimitedTokensTrimAsciiEdgesOnly() {
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues(" minecraft:stone ,\tminecraft:dirt\t", ','));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				PropertiesTokenizer.tokenizeValues(",minecraft:stone,,minecraft:dirt,", ','));
		assertEquals(List.of("\u001Cminecraft:stone", "minecraft:dirt\u001F"),
				PropertiesTokenizer.tokenizeValues("\u001Cminecraft:stone,minecraft:dirt\u001F", ','));
		assertEquals(List.of("\u2003minecraft:stone", "\u2003"),
				PropertiesTokenizer.tokenizeValues("\u2003minecraft:stone,\u2003", ','));
		assertEquals(List.of(),
				PropertiesTokenizer.tokenizeValues(" , ,\t", ','));
		assertEquals(List.of(),
				PropertiesTokenizer.tokenizeValues("", ','));
	}

	@Test
	void regexMetacharDelimitersStayLiteral() {
		assertEquals(List.of("a", "b.c", "d"),
				PropertiesTokenizer.tokenizeValues("a|b.c|d", '|'));
		assertEquals(List.of("a", "b", "c"),
				PropertiesTokenizer.tokenizeValues("a.b..c.", '.'));
		assertEquals(List.of("a+b"),
				PropertiesTokenizer.tokenizeValues("a+b", '*'));
	}
}
