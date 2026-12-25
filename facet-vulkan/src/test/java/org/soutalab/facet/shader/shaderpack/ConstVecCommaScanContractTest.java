package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vec2/ivec3 const-directive argument list is scanned in place
 * ({@code commaParts}) instead of {@code split(",", -1)} plus a trim
 * per part. The parts are the old reading's exactly: empty arguments
 * are kept, so a leading, doubled or trailing comma still counts
 * toward arity and refuses, ASCII whitespace around a part is
 * trimmed, and non-ASCII padding still refuses on parse. Commas
 * inside nested parentheses still split, as they did before: only
 * the vec4 path flattens nested constructors.
 */
class ConstVecCommaScanContractTest {

	private static List<Object> feed(ConstDirectiveParser.Type type, String value) {
		DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
		List<Object> accepted = new ArrayList<>();
		holder.acceptConstVec2Directive("v2", accepted::add);
		holder.acceptConstIVec3Directive("v3", accepted::add);
		String key = switch (type) {
			case VEC2 -> "v2";
			case IVEC3 -> "v3";
			default -> throw new IllegalArgumentException(type.name());
		};
		holder.processDirective(new ConstDirectiveParser.ConstDirective(type, key, value));
		return accepted;
	}

	@Test
	void canonicalSplatAndAsciiPaddedConstructorsAreUnchanged() {
		assertEquals(new Vector2f(0.5f, 0.25f),
				feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5, 0.25)").get(0));
		assertEquals(new Vector2f(0.5f, 0.5f),
				feed(ConstDirectiveParser.Type.VEC2, "vec2( 0.5 )").get(0));
		assertEquals(new Vector2f(0.5f, 0.25f),
				feed(ConstDirectiveParser.Type.VEC2, "vec2(\t0.5\r\n,\u000b0.25\f)").get(0));
		assertEquals(new Vector3i(1, 2, 3),
				feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, 2, 3)").get(0));
		assertEquals(new Vector3i(1, 1, 1),
				feed(ConstDirectiveParser.Type.IVEC3, "ivec3( 1 )").get(0));
		assertEquals(new Vector3i(1, 2, 3),
				feed(ConstDirectiveParser.Type.IVEC3, "ivec3(\t1,\r2\n,\u000b3\f)").get(0));
	}

	@Test
	void emptyArgumentsStillCountAndRefuse() {
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2()").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(,0.5)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5,)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5,,0.25)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2( , )").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3()").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1,,3)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, 2, 3,)").isEmpty());
	}

	@Test
	void wrongCountsAndNonAsciiPaddingStillRefuse() {
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5, 0.25, 0.125)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, 2)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, 2, 3, 4)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(\u20030.5, 0.25)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5, 0.25\u001f)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, \u30002, 3)").isEmpty());
		// A nested constructor's comma still splits flat, so the
		// first part is the unparseable "vec2(0.5", as before.
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(vec2(0.5, 0.25))").isEmpty());
	}
}
