package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The simple tokenizer splits a whitespace-delimited value on ASCII
 * {@code \s+}, but the full tokenizer (a quote, backslash or bracket
 * anywhere in the value) split on {@code Character.isWhitespace}, so a
 * Unicode space separated tokens only when a quote appeared elsewhere.
 * Both paths now use the same ASCII whitespace set; a quoted space still
 * stays inside its token.
 */
class PropertiesTokenizerUnicodeWhitespaceContractTest {

	private static List<String> tokenize(String value) {
		return PropertiesTokenizer.tokenizeValues(value, ' ');
	}

	@Test
	void unicodeSpacesDoNotSeparateFullPathTokens() {
		assertEquals(List.of("minecraft:stone\u2003minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u2003minecraft:dirt \"minecraft:glass\""));
		assertEquals(List.of("minecraft:stone\u3000minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u3000minecraft:dirt \"minecraft:glass\""));
		assertEquals(List.of("minecraft:stone\u2028minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u2028minecraft:dirt \"minecraft:glass\""));
	}

	@Test
	void unicodeAndControlSeparatorsMatchTheSimplePath() {
		assertEquals(List.of("minecraft:stone\u1680minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u1680minecraft:dirt \"minecraft:glass\""));
		assertEquals(List.of("minecraft:stone\u001Cminecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u001Cminecraft:dirt \"minecraft:glass\""));
		assertEquals(List.of("minecraft:stone\u00A0minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u00A0minecraft:dirt \"minecraft:glass\""));
	}

	@Test
	void canonicalAsciiWhitespaceAndQuotedSpacesAreUnchanged() {
		assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone minecraft:dirt \"minecraft:glass\""));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				tokenize("\tminecraft:stone\r\nminecraft:dirt"));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt", "minecraft:glass"),
				tokenize("minecraft:stone\u000B\fminecraft:dirt \"minecraft:glass\""));
		assertEquals(List.of("minecraft:stone block", "minecraft:dirt"),
				tokenize("\"minecraft:stone block\" minecraft:dirt"));
	}
}
