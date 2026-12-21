package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InternalTextureFormat;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Gaux4FormatCaseContractTest {

	private static InternalTextureFormat formatFor(String value) {
		PackRenderTargetDirectives directives = new PackRenderTargetDirectives(Set.of(7));
		directives.acceptDirectives(new DirectiveHolder() {
			@Override public void acceptUniformDirective(String name, Runnable onDetected) {}
			@Override public void acceptCommentStringDirective(String name, Consumer<String> consumer) {
				if ("GAUX4FORMAT".equals(name)) {
					consumer.accept(value);
				}
			}
			@Override public void acceptCommentIntDirective(String name, IntConsumer consumer) {}
			@Override public void acceptCommentFloatDirective(String name, FloatConsumer consumer) {}
			@Override public void acceptConstBooleanDirective(String name, BooleanConsumer consumer) {}
			@Override public void acceptConstStringDirective(String name, Consumer<String> consumer) {}
			@Override public void acceptConstIntDirective(String name, IntConsumer consumer) {}
			@Override public void acceptConstFloatDirective(String name, FloatConsumer consumer) {}
			@Override public void acceptConstVec2Directive(String name, Consumer<Vector2f> consumer) {}
			@Override public void acceptConstIVec3Directive(String name, Consumer<Vector3i> consumer) {}
			@Override public void acceptConstVec4Directive(String name, Consumer<Vector4f> consumer) {}
		});
		return directives.getRenderTargetSettings().get(7).getInternalFormat();
	}

	@Test
	void lowerAndMixedCaseFormatsAreRecognised() {
		assertEquals(InternalTextureFormat.RGBA32F, formatFor("rgba32f"));
		assertEquals(InternalTextureFormat.RGB32F, formatFor("Rgb32F"));
		assertEquals(InternalTextureFormat.RGB16, formatFor("rgb16"));
	}

	@Test
	void canonicalFormatsAreUnchanged() {
		assertEquals(InternalTextureFormat.RGBA32F, formatFor("RGBA32F"));
		assertEquals(InternalTextureFormat.RGB32F, formatFor("RGB32F"));
		assertEquals(InternalTextureFormat.RGB16, formatFor("RGB16"));
	}

	@Test
	void otherFormatsStillWarnAndIgnore() {
		assertEquals(InternalTextureFormat.RGBA, formatFor("RGBA16F"));
		assertEquals(InternalTextureFormat.RGBA, formatFor("rgba16f"));
		assertEquals(InternalTextureFormat.RGBA, formatFor(""));
	}
}
