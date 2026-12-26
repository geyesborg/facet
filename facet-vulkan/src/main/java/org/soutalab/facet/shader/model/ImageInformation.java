package org.soutalab.facet.shader.model;

import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.soutalab.facet.shader.model.PixelFormat;
import org.soutalab.facet.shader.model.PixelType;
import org.soutalab.facet.shader.model.TextureType;

public record ImageInformation(String name, String samplerName, TextureType target, PixelFormat format,
							   InternalTextureFormat internalTextureFormat,
							   PixelType type, int width, int height, int depth, boolean clear, boolean isRelative,
							   float relativeWidth, float relativeHeight) {

	// The image.<name> parser only ever stores a positive depth with
	// either positive absolute width/height or finite positive relative
	// scales (the unused pair as 0/0 or 1.0/1.0); refuse the rest here,
	// naming the field, so direct construction cannot freeze a
	// declaration the parser would have log-and-dropped.
	public ImageInformation {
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
}
