package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.joml.Vector4f;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class PackRenderTargetDirectives {
	public static final ImmutableList<String> LEGACY_RENDER_TARGETS = ImmutableList.of(
		"gcolor",
		"gdepth",
		"gnormal",
		"composite",
		"gaux1",
		"gaux2",
		"gaux3",
		"gaux4"
	);

	// TODO: Instead of just passing this, the shader pack loader should try to figure out what color buffers are in
	//       use.
	public static final Set<Integer> BASELINE_SUPPORTED_RENDER_TARGETS;

	static {
		ImmutableSet.Builder<Integer> builder = ImmutableSet.builder();

		for (int i = 0; i < IrisLimits.MAX_COLOR_BUFFERS; i++) {
			builder.add(i);
		}

		BASELINE_SUPPORTED_RENDER_TARGETS = builder.build();
	}

	private final Int2ObjectMap<RenderTargetSettings> renderTargetSettings;

	PackRenderTargetDirectives(Set<Integer> supportedRenderTargets) {
		this.renderTargetSettings = new Int2ObjectOpenHashMap<>();

		supportedRenderTargets.forEach(
				(index) -> renderTargetSettings.put(index, new RenderTargetSettings()));

		// Colortex5 is commonly used as a TAA/previous-frame history buffer. Shader packs such as
		// Bliss rely on it holding HDR lighting for screen-space GI, even when they omit the format
		// directive, so use a float target unless the pack explicitly overrides it.
		Optional.ofNullable(renderTargetSettings.get(5)).ifPresent(colortex5 ->
				colortex5.requestedFormat = InternalTextureFormat.RGBA16F);
	}

	/**
	 * Copy the per-buffer settings the source accumulated (format, clear,
	 * clear colour) for every supported index, deep-copying each settings
	 * object so later directive acceptance on either instance cannot leak
	 * into the other. Indices the source never had keep the fresh defaults.
	 */
	PackRenderTargetDirectives(Set<Integer> supportedRenderTargets, PackRenderTargetDirectives source) {
		this(supportedRenderTargets);

		supportedRenderTargets.forEach((index) -> {
			RenderTargetSettings settings = source.renderTargetSettings.get(index);

			if (settings != null) {
				renderTargetSettings.put(index, new RenderTargetSettings(settings));
			}
		});
	}

	public IntList getBuffersToBeCleared() {
		IntList buffersToBeCleared = new IntArrayList();

		renderTargetSettings.forEach((index, settings) -> {
			if (settings.shouldClear()) {
				buffersToBeCleared.add(index);
			}
		});

		return buffersToBeCleared;
	}

	public Map<Integer, RenderTargetSettings> getRenderTargetSettings() {
		// A deep-copied snapshot, not an unmodifiable view over the live
		// table: the view blocked map writes but not movement, so a later
		// acceptDirectives rewrote the format/clear answers a consumer had
		// already read, and the clear-colour vector inside each settings
		// object was the table's own, writable by any holder. Iteration
		// order matches the table's at call time. Callers are pack-compile
		// time only, so copying at most MAX_COLOR_BUFFERS entries is cheap
		// and needs no cache to keep in sync with directive acceptance.
		Map<Integer, RenderTargetSettings> snapshot = new LinkedHashMap<>();
		renderTargetSettings.forEach((index, settings) ->
				snapshot.put(index, new RenderTargetSettings(settings)));
		return Collections.unmodifiableMap(snapshot);
	}

	public void acceptDirectives(DirectiveHolder directives) {
		Optional.ofNullable(renderTargetSettings.get(7)).ifPresent(colortex7 -> {
			// Handle legacy GAUX4FORMAT directives

			directives.acceptCommentStringDirective("GAUX4FORMAT", format -> {
				// The format token is a fixed known name, recognised in
				// any case like the format tokens shaders.properties
				// upper-cases before InternalTextureFormat.fromString:
				// rgba32f names the same format, not an unknown one.
				if ("RGBA32F".equalsIgnoreCase(format)) {
					colortex7.requestedFormat = InternalTextureFormat.RGBA32F;
				} else if ("RGB32F".equalsIgnoreCase(format)) {
					colortex7.requestedFormat = InternalTextureFormat.RGB32F;
				} else if ("RGB16".equalsIgnoreCase(format)) {
					colortex7.requestedFormat = InternalTextureFormat.RGB16;
				} else {
					ShaderLogger.LOGGER.warn("Ignoring GAUX4FORMAT directive /* GAUX4FORMAT:" + format + "*/ because " + format
						+ " must be RGBA32F, RGB32F, or RGB16. Use `const int colortex7Format = " + format + ";` + instead.");
				}
			});
		});

		// If a shaderpack declares a gdepth uniform (even if it is not actually sampled or even of the correct type),
		// we upgrade the format of gdepth / colortex1 to RGBA32F if it is currently RGBA.
		Optional.ofNullable(renderTargetSettings.get(1)).ifPresent(gdepth -> {
			directives.acceptUniformDirective("gdepth", () -> {
				if (gdepth.requestedFormat == InternalTextureFormat.RGBA) {
					gdepth.requestedFormat = InternalTextureFormat.RGBA32F;
				}
			});
		});

		renderTargetSettings.forEach((index, settings) -> {
			acceptBufferDirectives(directives, settings, "colortex" + index);

			if (index < LEGACY_RENDER_TARGETS.size()) {
				acceptBufferDirectives(directives, settings, LEGACY_RENDER_TARGETS.get(index));
			}
		});
	}

	private void acceptBufferDirectives(DirectiveHolder directives, RenderTargetSettings settings, String bufferName) {
		directives.acceptConstStringDirective(bufferName + "Format", format -> {
			Optional<InternalTextureFormat> internalFormat = InternalTextureFormat.fromString(format);

			if (internalFormat.isPresent()) {
				settings.requestedFormat = internalFormat.get();
			} else {
				ShaderLogger.LOGGER.warn("Unrecognized internal texture format " + format + " specified for " + bufferName + "Format, ignoring.");
			}
		});

		// TODO: Only for composite and deferred
		directives.acceptConstBooleanDirective(bufferName + "Clear",
				shouldClear -> settings.clear = shouldClear);

		// TODO: Only for composite, deferred, and final

		// Note: This is still relevant even if shouldClear is false,
		// since this will be the initial color of the buffer.
		directives.acceptConstVec4Directive(bufferName + "ClearColor",
				clearColor -> settings.clearColor = clearColor);
	}

	public static final class RenderTargetSettings {
		private InternalTextureFormat requestedFormat;
		private boolean clear;
		private Vector4f clearColor;

		public RenderTargetSettings() {
			this.requestedFormat = InternalTextureFormat.RGBA;
			this.clear = true;
			this.clearColor = null;
		}

		RenderTargetSettings(RenderTargetSettings other) {
			this.requestedFormat = other.requestedFormat;
			this.clear = other.clear;
			this.clearColor = other.clearColor == null ? null : new Vector4f(other.clearColor);
		}

		public InternalTextureFormat getInternalFormat() {
			return requestedFormat;
		}

		public boolean shouldClear() {
			return clear;
		}

		public Optional<Vector4f> getClearColor() {
			// A copy: Vector4f is mutable, so handing out the field itself
			// let any holder rewrite this buffer's clear colour in place.
			return clearColor == null ? Optional.empty() : Optional.of(new Vector4f(clearColor));
		}

		@Override
		public String toString() {
			return "RenderTargetSettings{" +
					"requestedFormat=" + requestedFormat +
					", clear=" + clear +
					", clearColor=" + clearColor +
					'}';
		}
	}
}
