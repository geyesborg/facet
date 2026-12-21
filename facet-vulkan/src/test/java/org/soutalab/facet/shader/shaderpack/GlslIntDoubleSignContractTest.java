package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code parseGlslInt} strips one sign and any {@code 0x} prefix,
 * then hands the rest to {@link Long#parseLong} - which accepts a
 * second sign and non-ASCII digits, so {@code const int} values
 * {@code ++1} / {@code +-1} / {@code --1} / {@code 0x+1} /
 * {@code 0x-1} landed as genuine values instead of refusing like
 * the other non-GLSL spellings ({@code 08}, {@code 12u}). Only
 * ASCII digits for the radix may remain; canonical decimal, octal
 * and hex spellings with a single sign are unchanged.
 */
class GlslIntDoubleSignContractTest {

	@Test
	void doubleSignSpellingsAreRefused() {
		for (String value : new String[] {"++1", "+-1", "--1", "-+1", "0x+1", "0x-1", "+0x+1"}) {
			assertThrows(NumberFormatException.class,
					() -> ConstDirectiveParser.parseGlslInt(value), value);
		}
	}

	@Test
	void nonAsciiDigitsAreRefused() {
		// Arabic-Indic digits: Character.digit reads them as 12,
		// but they are not a GLSL literal.
		assertThrows(NumberFormatException.class,
				() -> ConstDirectiveParser.parseGlslInt("١٢"));
	}

	@Test
	void doubleSignDirectiveDropsAndKeepsEarlierValue() {
		DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
		AtomicInteger seen = new AtomicInteger(-1);
		holder.acceptConstIntDirective("someInt", seen::set);

		holder.processDirective(new ConstDirectiveParser.ConstDirective(
				ConstDirectiveParser.Type.INT, "someInt", "2048"));
		assertEquals(2048, seen.get());

		holder.processDirective(new ConstDirectiveParser.ConstDirective(
				ConstDirectiveParser.Type.INT, "someInt", "++1"));
		assertEquals(2048, seen.get(), "a double-sign value must drop, not overwrite");
	}

	@Test
	void canonicalSpellingsAreUnchanged() {
		assertEquals(2048, ConstDirectiveParser.parseGlslInt("2048"));
		assertEquals(8, ConstDirectiveParser.parseGlslInt("010"));
		assertEquals(2048, ConstDirectiveParser.parseGlslInt("0x800"));
		assertEquals(-16, ConstDirectiveParser.parseGlslInt("-0X10"));
		assertEquals(7, ConstDirectiveParser.parseGlslInt("+7"));
		assertEquals(-7, ConstDirectiveParser.parseGlslInt("-7"));
		assertEquals(0, ConstDirectiveParser.parseGlslInt("0"));
		assertThrows(NumberFormatException.class, () -> ConstDirectiveParser.parseGlslInt("08"));
		assertThrows(NumberFormatException.class, () -> ConstDirectiveParser.parseGlslInt("12u"));
	}
}
