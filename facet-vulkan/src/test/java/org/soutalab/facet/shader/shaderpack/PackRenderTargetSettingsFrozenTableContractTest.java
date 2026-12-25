package org.soutalab.facet.shader.shaderpack;

import org.joml.Vector2f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InternalTextureFormat;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * getRenderTargetSettings handed out an unmodifiable view over the live
 * table. The view blocked map writes, but the settings objects inside it
 * were the table's own: a later acceptDirectives rewrote the format and
 * clear answers a consumer had already read, and the clear-colour
 * Vector4f was writable in place by any holder. The handed-out table is
 * now a deep-copied snapshot, and getClearColor answers a copy.
 */
class PackRenderTargetSettingsFrozenTableContractTest {

	/** Captures the const-directive consumers acceptDirectives registers. */
	private static final class CapturingHolder implements DirectiveHolder {
		final Map<String, Consumer<String>> strings = new HashMap<>();
		final Map<String, BooleanConsumer> booleans = new HashMap<>();
		final Map<String, Consumer<Vector4f>> vec4s = new HashMap<>();

		@Override public void acceptUniformDirective(String name, Runnable onDetected) {}
		@Override public void acceptCommentStringDirective(String name, Consumer<String> consumer) {}
		@Override public void acceptCommentIntDirective(String name, IntConsumer consumer) {}
		@Override public void acceptCommentFloatDirective(String name, FloatConsumer consumer) {}
		@Override public void acceptConstBooleanDirective(String name, BooleanConsumer consumer) {
			booleans.put(name, consumer);
		}
		@Override public void acceptConstStringDirective(String name, Consumer<String> consumer) {
			strings.put(name, consumer);
		}
		@Override public void acceptConstIntDirective(String name, IntConsumer consumer) {}
		@Override public void acceptConstFloatDirective(String name, FloatConsumer consumer) {}
		@Override public void acceptConstVec2Directive(String name, Consumer<Vector2f> consumer) {}
		@Override public void acceptConstIVec3Directive(String name, Consumer<Vector3i> consumer) {}
		@Override public void acceptConstVec4Directive(String name, Consumer<Vector4f> consumer) {
			vec4s.put(name, consumer);
		}
	}

	private static CapturingHolder accept(PackRenderTargetDirectives directives) {
		CapturingHolder holder = new CapturingHolder();
		directives.acceptDirectives(holder);
		return holder;
	}

	private static PackRenderTargetDirectives declared() {
		PackRenderTargetDirectives directives = new PackRenderTargetDirectives(Set.of(0, 2, 5));
		CapturingHolder holder = accept(directives);
		holder.strings.get("colortex2Format").accept("RGBA16F");
		holder.booleans.get("colortex2Clear").accept(false);
		holder.vec4s.get("colortex2ClearColor").accept(new Vector4f(0.25f, 0.5f, 0.75f, 1.0f));
		return directives;
	}

	@Test
	void snapshotDoesNotMoveWhenDirectivesAreAcceptedLater() {
		PackRenderTargetDirectives directives = declared();
		Map<Integer, PackRenderTargetDirectives.RenderTargetSettings> snapshot =
				directives.getRenderTargetSettings();

		CapturingHolder later = accept(directives);
		later.strings.get("colortex2Format").accept("RGBA32F");
		later.booleans.get("colortex2Clear").accept(true);
		later.vec4s.get("colortex2ClearColor").accept(new Vector4f(1.0f, 0.0f, 0.0f, 1.0f));

		assertEquals(InternalTextureFormat.RGBA16F, snapshot.get(2).getInternalFormat());
		assertFalse(snapshot.get(2).shouldClear());
		assertEquals(0.25f, snapshot.get(2).getClearColor().orElseThrow().x, 0.0f);
		assertEquals(0.75f, snapshot.get(2).getClearColor().orElseThrow().z, 0.0f);

		Map<Integer, PackRenderTargetDirectives.RenderTargetSettings> fresh =
				directives.getRenderTargetSettings();
		assertEquals(InternalTextureFormat.RGBA32F, fresh.get(2).getInternalFormat());
		assertTrue(fresh.get(2).shouldClear());
		assertEquals(1.0f, fresh.get(2).getClearColor().orElseThrow().x, 0.0f);
		assertNotSame(snapshot.get(2), fresh.get(2));
		assertThrows(UnsupportedOperationException.class,
				() -> snapshot.put(9, snapshot.get(2)));
	}

	@Test
	void mutatingAHandedOutClearColorDoesNotRewriteTheTable() {
		PackRenderTargetDirectives directives = declared();
		PackRenderTargetDirectives.RenderTargetSettings settings =
				directives.getRenderTargetSettings().get(2);

		settings.getClearColor().orElseThrow().set(9.0f, 9.0f, 9.0f, 9.0f);

		// Neither the same settings object nor a fresh snapshot moved.
		assertEquals(0.25f, settings.getClearColor().orElseThrow().x, 0.0f);
		assertEquals(0.5f, directives.getRenderTargetSettings().get(2)
				.getClearColor().orElseThrow().y, 0.0f);
	}

	@Test
	void defaultsAndAbsentIndicesArePreserved() {
		Map<Integer, PackRenderTargetDirectives.RenderTargetSettings> snapshot =
				declared().getRenderTargetSettings();

		assertEquals(Set.of(0, 2, 5), snapshot.keySet());
		assertEquals(InternalTextureFormat.RGBA, snapshot.get(0).getInternalFormat());
		assertTrue(snapshot.get(0).shouldClear());
		assertTrue(snapshot.get(0).getClearColor().isEmpty());
		// The colortex5 history-buffer float default survives the snapshot.
		assertEquals(InternalTextureFormat.RGBA16F, snapshot.get(5).getInternalFormat());
		assertNull(snapshot.get(3));
	}
}
