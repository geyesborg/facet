package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConstVecTrailingCommaContractTest {

	private static List<Object> feed(ConstDirectiveParser.Type type, String value) {
		DispatchingDirectiveHolder holder = new DispatchingDirectiveHolder();
		List<Object> accepted = new ArrayList<>();
		holder.acceptConstVec2Directive("v2", accepted::add);
		holder.acceptConstIVec3Directive("v3", accepted::add);
		holder.acceptConstVec4Directive("v4", accepted::add);
		String key = switch (type) {
			case VEC2 -> "v2";
			case IVEC3 -> "v3";
			case VEC4 -> "v4";
			default -> throw new IllegalArgumentException(type.name());
		};
		holder.processDirective(new ConstDirectiveParser.ConstDirective(type, key, value));
		return accepted;
	}

	@Test
	void trailingCommaConstructorsAreRefused() {
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5, 0.5,)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5,)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, 2, 3,)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1,)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC4, "vec4(1.0, 2.0, 3.0, 4.0,)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC4, "vec4(1.0,)").isEmpty());
	}

	@Test
	void canonicalAndSplatConstructorsAreUnchanged() {
		assertEquals(new Vector2f(0.5f, 0.25f),
				feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5, 0.25)").get(0));
		assertEquals(new Vector2f(0.5f, 0.5f),
				feed(ConstDirectiveParser.Type.VEC2, "vec2(0.5)").get(0));
		assertEquals(new Vector3i(1, 2, 3),
				feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1, 2, 3)").get(0));
		assertEquals(new Vector3i(1, 1, 1),
				feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1)").get(0));
		assertEquals(new Vector4f(1.0f, 2.0f, 3.0f, 4.0f),
				feed(ConstDirectiveParser.Type.VEC4, "vec4(1.0, 2.0, 3.0, 4.0)").get(0));
		assertEquals(new Vector4f(1.0f, 1.0f, 1.0f, 1.0f),
				feed(ConstDirectiveParser.Type.VEC4, "vec4(1.0)").get(0));
	}

	@Test
	void otherMalformedConstructorsStillRefuse() {
		assertTrue(feed(ConstDirectiveParser.Type.VEC2, "vec2(,0.5)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.IVEC3, "ivec3(1,,3)").isEmpty());
		assertTrue(feed(ConstDirectiveParser.Type.VEC4, "vec4(1.0, 2.0, 3.0)").isEmpty());
	}
}
