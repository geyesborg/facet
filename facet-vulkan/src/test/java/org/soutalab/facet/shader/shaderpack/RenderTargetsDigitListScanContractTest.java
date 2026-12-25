package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RenderTargetsDigitListScanContractTest {

	@Test
	void canonicalListsKeepOrderAndFirstOccurrenceWins() {
		// The in-place segment scan replaces split/trim/parseInt plus a
		// LinkedHashSet; order and dedupe must read exactly as before.
		assertArrayEquals(new int[]{0, 1, 4}, ProgramDirectives.parseDigitList("0, 1, 4"));
		assertArrayEquals(new int[]{3, 1, 2}, ProgramDirectives.parseDigitList("3,1,3,2,1"));
		assertArrayEquals(new int[]{15, 0}, ProgramDirectives.parseDigitList("15,15,0,15"));
		assertArrayEquals(new int[]{1}, ProgramDirectives.parseDigitList("00000000000000000001"));
	}

	@Test
	void blankDirectiveIsTheEmptyList() {
		assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList(""));
		assertArrayEquals(new int[]{}, ProgramDirectives.parseDigitList(" \t\r\n\u000b\f"));
	}

	@Test
	void emptyTokensRefuseWhereverTheySit() {
		assertNull(ProgramDirectives.parseDigitList(",0"));
		assertNull(ProgramDirectives.parseDigitList("0,,1"));
		assertNull(ProgramDirectives.parseDigitList("0,1,"));
		assertNull(ProgramDirectives.parseDigitList(","));
		assertNull(ProgramDirectives.parseDigitList("0, "));
	}

	@Test
	void unusableTokensRefuseInsteadOfLandingAsThePlainTarget() {
		assertNull(ProgramDirectives.parseDigitList("0,-1"));
		assertNull(ProgramDirectives.parseDigitList("0,+1"));
		assertNull(ProgramDirectives.parseDigitList("0,1a"));
		assertNull(ProgramDirectives.parseDigitList("0,\u0661"));
		assertNull(ProgramDirectives.parseDigitList("\u00010"));
		assertNull(ProgramDirectives.parseDigitList("0,\u20031"));
		assertNull(ProgramDirectives.parseDigitList("\u2003"));
	}

	@Test
	void outOfRangeValuesRefuse() {
		assertNull(ProgramDirectives.parseDigitList("0,16"));
		assertNull(ProgramDirectives.parseDigitList("00016"));
		// Past Integer.MAX_VALUE refused through parseInt's
		// NumberFormatException before; the scan refuses it the same way,
		// while a long run of leading zeros still lands on its value.
		assertNull(ProgramDirectives.parseDigitList("0,2147483648"));
		assertNull(ProgramDirectives.parseDigitList("0,99999999999999999999999"));
	}
}
