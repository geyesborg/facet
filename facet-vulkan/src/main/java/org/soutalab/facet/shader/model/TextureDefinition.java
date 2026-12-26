package org.soutalab.facet.shader.model;

import java.util.Objects;

import lombok.Getter;

@Getter
public abstract class TextureDefinition {
	protected String name;

	protected static String requirePath(String path, String field) {
		Objects.requireNonNull(path, field);
		if (path.isEmpty()) {
			throw new IllegalArgumentException(field + " must not be empty");
		}
		return path;
	}

    public static class PNGDefinition extends TextureDefinition {
		public PNGDefinition(String name) {
			this.name = requirePath(name, "name");
		}
	}

	@Getter
    public static class RawDefinition extends TextureDefinition {
		private final TextureType target;
		private final int sizeX;
		private final int sizeY;
		private final int sizeZ;
		private final InternalTextureFormat internalFormat;
		private final PixelFormat format;
		private final PixelType pixelType;

		public RawDefinition(String path, TextureType target, InternalTextureFormat internalFormat, int sizeX, int sizeY, int sizeZ, PixelFormat format, PixelType pixelType) {
			// The shaders.properties parser already refuses every shape
			// below (empty path, unknown type/format tokens, non-positive
			// sizes); direct construction must not freeze one the parser
			// would have dropped. sizeY/sizeZ stay allowed at 0: the 1D
			// form carries 0/0 and the 2D form 0 for sizeZ.
			this.name = requirePath(path, "path");
			this.target = Objects.requireNonNull(target, "target");
			if (sizeX <= 0) {
				throw new IllegalArgumentException("sizeX must be positive: " + sizeX);
			}
			if (sizeY < 0) {
				throw new IllegalArgumentException("sizeY must not be negative: " + sizeY);
			}
			if (sizeZ < 0) {
				throw new IllegalArgumentException("sizeZ must not be negative: " + sizeZ);
			}
			this.sizeX = sizeX;
			this.sizeY = sizeY;
			this.sizeZ = sizeZ;
			this.internalFormat = Objects.requireNonNull(internalFormat, "internalFormat");
			this.format = Objects.requireNonNull(format, "format");
			this.pixelType = Objects.requireNonNull(pixelType, "pixelType");
		}

    }
}
