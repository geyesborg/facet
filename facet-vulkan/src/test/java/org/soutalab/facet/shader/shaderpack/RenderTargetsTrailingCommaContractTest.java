package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderTargetsTrailingCommaContractTest {

	@Test
	void trailingCommaRefusesInsteadOfLandingAsTheShorterList() {
		// split(",") discards the trailing empty token, so "0,1," used to
		// land as [0, 1] even though an empty token before or between
		// commas makes the whole directive unusable.
		assertNull(ProgramDirectives.parseDigitList("0,1,"));
		assertNull(ProgramDirectives.parseDigitList("0,"));
	}

	@Test
	void trailingCommaDirectiveIsFlaggedUnknown() {
		ProgramSource source = new ProgramSource("composite", null, null, null, null,
				"#version 120\n/* RENDERTARGETS: 0,1, */\nvoid main() {}\n", null, null, null);
		ProgramDirectives directives = source.getDirectives();
		assertArrayEquals(new int[]{0}, directives.getDrawBuffers());
		assertTrue(directives.hasUnknownDrawBuffers());
	}

	@Test
	void canonicalListsAreUnchanged() {
		assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigitList("0,1"));
		assertArrayEquals(new int[]{0, 1, 4}, ProgramDirectives.parseDigitList("0, 1, 4"));
		assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigitList("0,0,1"));
		assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList(""));
		assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList("  "));
	}

	@Test
	void otherInvalidListsStillRefuse() {
		assertNull(ProgramDirectives.parseDigitList(",0,1"));
		assertNull(ProgramDirectives.parseDigitList("0,,1"));
		assertNull(ProgramDirectives.parseDigitList("0,-1"));
		assertNull(ProgramDirectives.parseDigitList("0,16"));
		assertNull(ProgramDirectives.parseDigitList("0,x"));
	}
}
