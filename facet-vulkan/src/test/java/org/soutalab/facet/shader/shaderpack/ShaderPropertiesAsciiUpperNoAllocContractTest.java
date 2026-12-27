package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code ShaderProperties.asciiUpper} upper-cases the
 * {@code particles.ordering} value and the three custom-image format
 * tokens before their enum lookups. Canonical tokens ({@code MIXED},
 * {@code RGBA16F}, {@code UNSIGNED_BYTE}) are already upper-case, so
 * the helper must hand an unchanged token back as-is instead of
 * building a {@code StringBuilder} and a fresh {@code String} per
 * lookup. Lower/mixed spellings still fold ASCII-only, and Unicode
 * lookalikes stay unfolded so they refuse as unknown exactly as
 * before.
 */
class ShaderPropertiesAsciiUpperNoAllocContractTest {

	@Test
	void alreadyUpperCaseTokenIsReturnedUnchanged() {
		String mixed = new String("MIXED");
		assertSame(mixed, ShaderProperties.asciiUpper(mixed));
		String format = new String("RGBA16F");
		assertSame(format, ShaderProperties.asciiUpper(format));
		String type = new String("UNSIGNED_BYTE");
		assertSame(type, ShaderProperties.asciiUpper(type));
		String empty = new String("");
		assertSame(empty, ShaderProperties.asciiUpper(empty));
	}

	@Test
	void unicodeLookalikesAreNotFolded() {
		String dotless = new String("M\u0131XED");
		assertSame(dotless, ShaderProperties.asciiUpper(dotless));
		String longS = new String("RGBA8_\u017fNORM");
		assertSame(longS, ShaderProperties.asciiUpper(longS));
		assertEquals("M\u0131XED", ShaderProperties.asciiUpper("m\u0131xed"));
	}

	@Test
	void lowerAndMixedSpellingsStillFold() {
		assertEquals("MIXED", ShaderProperties.asciiUpper("mixed"));
		assertEquals("RGBA16F", ShaderProperties.asciiUpper("rgba16f"));
		assertEquals("RGBA8_SNORM", ShaderProperties.asciiUpper("Rgba8_Snorm"));
		assertEquals("UNSIGNED_BYTE", ShaderProperties.asciiUpper("unsigned_byte"));
		assertEquals("AFTER", ShaderProperties.asciiUpper("After"));
		assertEquals("A", ShaderProperties.asciiUpper("a"));
		assertEquals("Z9_", ShaderProperties.asciiUpper("z9_"));
	}
}
