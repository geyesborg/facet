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
		// canonical names resolve, exactly as valueOf resolved them;
		// null still throws NullPointerException from the switch.
		return switch (name) {
			case "RED" -> Optional.of(RED);
			case "RG" -> Optional.of(RG);
			case "RGB" -> Optional.of(RGB);
			case "BGR" -> Optional.of(BGR);
			case "RGBA" -> Optional.of(RGBA);
			case "BGRA" -> Optional.of(BGRA);
			case "RED_INTEGER" -> Optional.of(RED_INTEGER);
			case "RG_INTEGER" -> Optional.of(RG_INTEGER);
			case "RGB_INTEGER" -> Optional.of(RGB_INTEGER);
			case "BGR_INTEGER" -> Optional.of(BGR_INTEGER);
			case "RGBA_INTEGER" -> Optional.of(RGBA_INTEGER);
			case "BGRA_INTEGER" -> Optional.of(BGRA_INTEGER);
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
