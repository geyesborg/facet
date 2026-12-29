package org.soutalab.facet.shader.model;

import org.soutalab.facet.shader.model.GlVersion;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.util.Optional;

public enum PixelFormat {
	RED(GL11.GL_RED, GlVersion.GL_11, false),
	RG(GL30.GL_RG, GlVersion.GL_30, false),
	RGB(GL11.GL_RGB, GlVersion.GL_11, false),
	BGR(GL12.GL_BGR, GlVersion.GL_12, false),
	RGBA(GL11.GL_RGBA, GlVersion.GL_11, false),
	BGRA(GL12.GL_BGRA, GlVersion.GL_12, false),
	RED_INTEGER(GL30.GL_RED_INTEGER, GlVersion.GL_30, true),
	RG_INTEGER(GL30.GL_RG_INTEGER, GlVersion.GL_30, true),
	RGB_INTEGER(GL30.GL_RGB_INTEGER, GlVersion.GL_30, true),
	BGR_INTEGER(GL30.GL_BGR_INTEGER, GlVersion.GL_30, true),
	RGBA_INTEGER(GL30.GL_RGBA_INTEGER, GlVersion.GL_30, true),
	BGRA_INTEGER(GL30.GL_BGRA_INTEGER, GlVersion.GL_30, true);

	// One cached Optional per format: fromString returns this instead
	// of allocating a fresh Optional.of(...) on every hit. Optional
	// is immutable, so sharing it changes no caller-visible value.
	private final Optional<PixelFormat> cached = Optional.of(this);

	private final int glFormat;
	private final GlVersion minimumGlVersion;
	private final boolean isInteger;

	PixelFormat(int glFormat, GlVersion minimumGlVersion, boolean isInteger) {
		this.glFormat = glFormat;
		this.minimumGlVersion = minimumGlVersion;
		this.isInteger = isInteger;
	}

	public static Optional<PixelFormat> fromString(String name) {
		// Exact switch instead of valueOf in a try/catch: a mistyped
		// pack spelling is refused without throwing. Only the twelve
		// canonical names resolve, exactly as valueOf resolved them,
		// each returning its one cached Optional; null still throws
		// NullPointerException from the switch.
		return switch (name) {
			case "RED" -> RED.cached;
			case "RG" -> RG.cached;
			case "RGB" -> RGB.cached;
			case "BGR" -> BGR.cached;
			case "RGBA" -> RGBA.cached;
			case "BGRA" -> BGRA.cached;
			case "RED_INTEGER" -> RED_INTEGER.cached;
			case "RG_INTEGER" -> RG_INTEGER.cached;
			case "RGB_INTEGER" -> RGB_INTEGER.cached;
			case "BGR_INTEGER" -> BGR_INTEGER.cached;
			case "RGBA_INTEGER" -> RGBA_INTEGER.cached;
			case "BGRA_INTEGER" -> BGRA_INTEGER.cached;
			default -> Optional.empty();
		};
	}

	public int getGlFormat() {
		return glFormat;
	}

	public GlVersion getMinimumGlVersion() {
		return minimumGlVersion;
	}

	public boolean isInteger() {
		return isInteger;
	}
}
