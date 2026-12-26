package org.soutalab.facet.shader.model;

import java.util.Objects;

import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.soutalab.facet.shader.model.PixelFormat;
import org.soutalab.facet.shader.model.PixelType;
import org.soutalab.facet.shader.model.TextureType;

public record ImageInformation(String name, String samplerName, TextureType target, PixelFormat format,
							   InternalTextureFormat internalTextureFormat,
							   PixelType type, int width, int height, int depth, boolean clear, boolean isRelative,
							   float relativeWidth, float relativeHeight) {

	// The image.<name> parser only ever stores a plain identifier name
	// (non-empty, no dot/slash/whitespace), a sampler that is either
	// absent (null, from the none/null spellings) or the same plain
	// form, non-null target/format enums, and a positive depth with
	// either positive absolute width/height or finite positive relative
	// scales (the unused pair as 0/0 or 1.0/1.0); refuse the rest here,
	// naming the field, so direct construction cannot freeze a
	// declaration the parser would have log-and-dropped - a null
	// internal format or target otherwise only surfaces as an NPE in
	// FacetPackCompiler.buildCustomImages at pack compile.
	public ImageInformation {
		Objects.requireNonNull(name, "name");
		if (name.isEmpty() || name.indexOf('.') >= 0 || name.indexOf('/') >= 0
				|| containsWhitespace(name)) {
			throw new IllegalArgumentException(
					"name must be a plain identifier (non-empty, no dot, slash or whitespace): " + name);
		}
		if (samplerName != null && (samplerName.isEmpty() || samplerName.indexOf('.') >= 0
				|| samplerName.indexOf('/') >= 0
				|| containsWhitespace(samplerName)
				|| samplerName.equalsIgnoreCase("none") || samplerName.equalsIgnoreCase("null"))) {
			throw new IllegalArgumentException(
					"samplerName must be null (no sampler) or a plain identifier: " + samplerName);
		}
		Objects.requireNonNull(target, "target");
		Objects.requireNonNull(format, "format");
		Objects.requireNonNull(internalTextureFormat, "internalTextureFormat");
		Objects.requireNonNull(type, "type");
		if (depth <= 0) {
			throw new IllegalArgumentException("depth must be positive: " + depth);
		}
		if (isRelative) {
			if (!Float.isFinite(relativeWidth) || relativeWidth <= 0.0f) {
				throw new IllegalArgumentException(
						"relativeWidth must be finite and positive: " + relativeWidth);
			}
			if (!Float.isFinite(relativeHeight) || relativeHeight <= 0.0f) {
				throw new IllegalArgumentException(
						"relativeHeight must be finite and positive: " + relativeHeight);
			}
		} else {
			if (width <= 0) {
				throw new IllegalArgumentException("width must be positive: " + width);
			}
			if (height <= 0) {
				throw new IllegalArgumentException("height must be positive: " + height);
			}
		}
	}

	// Plain in-place scan instead of a chars() stream pipeline per
	// declaration at pack load; Character.isWhitespace over the same
	// UTF-16 code units chars() yielded, so the refused set is identical.
	static boolean containsWhitespace(String value) {
		for (int i = 0; i < value.length(); i++) {
			if (Character.isWhitespace(value.charAt(i))) {
				return true;
			}
		}
		return false;
	}
}
