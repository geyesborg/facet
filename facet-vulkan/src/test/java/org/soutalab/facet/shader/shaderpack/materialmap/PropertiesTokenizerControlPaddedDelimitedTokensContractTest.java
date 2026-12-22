package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The simple tokenizer trimmed non-whitespace-delimited parts with
 * {@code String.trim}, which removes every control at or below space,
 * so a control-padded token in a comma-delimited value landed as the
 * canonical token even though properties whitespace is ASCII. An
 * em-space pad already stayed in the token, and the full tokenizer
 * path keeps control pads too. Parts now trim ASCII whitespace only,
 * like the block entry and NBT sites in the same file.
 */
class PropertiesTokenizerControlPaddedDelimitedTokensContractTest {

	private static List<String> tokenize(String value) {
		return PropertiesTokenizer.tokenizeValues(value, ',');
	}

	@Test
	void controlPaddedTokensKeepTheirPad() {
		assertEquals(List.of("\u001Cminecraft:stone", "minecraft:dirt"),
				tokenize("\u001Cminecraft:stone,minecraft:dirt"));
		assertEquals(List.of("minecraft:stone\u001D", "minecraft:dirt"),
				tokenize("minecraft:stone\u001D,minecraft:dirt"));
		assertEquals(List.of("\u0001minecraft:stone", "minecraft:dirt\u001F"),
				tokenize("\u0001minecraft:stone,minecraft:dirt\u001F"));
	}

	@Test
	void controlOnlyPartIsATokenLikeAnEmSpacePart() {
		assertEquals(List.of("minecraft:stone", "\u001C", "minecraft:dirt"),
				tokenize("minecraft:stone,\u001C,minecraft:dirt"));
		assertEquals(List.of("minecraft:stone", "\u2003", "minecraft:dirt"),
				tokenize("minecraft:stone,\u2003,minecraft:dirt"));
	}

	@Test
	void canonicalAndAsciiPaddedFormsAreUnchanged() {
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				tokenize("minecraft:stone,minecraft:dirt"));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				tokenize(" minecraft:stone ,\tminecraft:dirt\t"));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				tokenize("\u000Bminecraft:stone\f,\r\nminecraft:dirt"));
		assertEquals(List.of("minecraft:stone", "minecraft:dirt"),
				tokenize("minecraft:stone,,minecraft:dirt"));
		assertEquals(List.of("\u2003minecraft:stone", "minecraft:dirt"),
				tokenize("\u2003minecraft:stone,minecraft:dirt"));
	}
}
