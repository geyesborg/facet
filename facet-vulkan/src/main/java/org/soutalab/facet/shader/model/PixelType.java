package org.soutalab.facet.shader.model;

import org.soutalab.facet.shader.model.GlVersion;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.util.Optional;

public enum PixelType {
	BYTE(GL11.GL_BYTE, GlVersion.GL_11),
	SHORT(GL11.GL_SHORT, GlVersion.GL_11),
	INT(GL11.GL_INT, GlVersion.GL_11),
	HALF_FLOAT(GL30.GL_HALF_FLOAT, GlVersion.GL_30),
	FLOAT(GL11.GL_FLOAT, GlVersion.GL_11),
	UNSIGNED_BYTE(GL11.GL_UNSIGNED_BYTE, GlVersion.GL_11),
	UNSIGNED_BYTE_3_3_2(GL12.GL_UNSIGNED_BYTE_3_3_2, GlVersion.GL_12),
	UNSIGNED_BYTE_2_3_3_REV(GL12.GL_UNSIGNED_BYTE_2_3_3_REV, GlVersion.GL_12),
	UNSIGNED_SHORT(GL11.GL_UNSIGNED_SHORT, GlVersion.GL_11),
	UNSIGNED_SHORT_5_6_5(GL12.GL_UNSIGNED_SHORT_5_6_5, GlVersion.GL_12),
	UNSIGNED_SHORT_5_6_5_REV(GL12.GL_UNSIGNED_SHORT_5_6_5_REV, GlVersion.GL_12),
	UNSIGNED_SHORT_4_4_4_4(GL12.GL_UNSIGNED_SHORT_4_4_4_4, GlVersion.GL_12),
	UNSIGNED_SHORT_4_4_4_4_REV(GL12.GL_UNSIGNED_SHORT_4_4_4_4_REV, GlVersion.GL_12),
	UNSIGNED_SHORT_5_5_5_1(GL12.GL_UNSIGNED_SHORT_5_5_5_1, GlVersion.GL_12),
	UNSIGNED_SHORT_1_5_5_5_REV(GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV, GlVersion.GL_12),
	UNSIGNED_INT(GL11.GL_UNSIGNED_INT, GlVersion.GL_11),
	UNSIGNED_INT_8_8_8_8(GL12.GL_UNSIGNED_INT_8_8_8_8, GlVersion.GL_12),
	UNSIGNED_INT_8_8_8_8_REV(GL12.GL_UNSIGNED_INT_8_8_8_8_REV, GlVersion.GL_12),
	UNSIGNED_INT_10_10_10_2(GL12.GL_UNSIGNED_INT_10_10_10_2, GlVersion.GL_12),
	UNSIGNED_INT_2_10_10_10_REV(GL12.GL_UNSIGNED_INT_2_10_10_10_REV, GlVersion.GL_12),
	UNSIGNED_INT_10F_11F_11F_REV(GL30.GL_UNSIGNED_INT_10F_11F_11F_REV, GlVersion.GL_30),
	UNSIGNED_INT_5_9_9_9_REV(GL30.GL_UNSIGNED_INT_5_9_9_9_REV, GlVersion.GL_30);

	private final int glFormat;
	private final GlVersion minimumGlVersion;

	PixelType(int glFormat, GlVersion minimumGlVersion) {
		this.glFormat = glFormat;
		this.minimumGlVersion = minimumGlVersion;
	}

	public static Optional<PixelType> fromString(String name) {
		return switch (name) {
			case "BYTE" -> Optional.of(BYTE);
			case "SHORT" -> Optional.of(SHORT);
			case "INT" -> Optional.of(INT);
			case "HALF_FLOAT" -> Optional.of(HALF_FLOAT);
			case "FLOAT" -> Optional.of(FLOAT);
			case "UNSIGNED_BYTE" -> Optional.of(UNSIGNED_BYTE);
			case "UNSIGNED_BYTE_3_3_2" -> Optional.of(UNSIGNED_BYTE_3_3_2);
			case "UNSIGNED_BYTE_2_3_3_REV" -> Optional.of(UNSIGNED_BYTE_2_3_3_REV);
			case "UNSIGNED_SHORT" -> Optional.of(UNSIGNED_SHORT);
			case "UNSIGNED_SHORT_5_6_5" -> Optional.of(UNSIGNED_SHORT_5_6_5);
			case "UNSIGNED_SHORT_5_6_5_REV" -> Optional.of(UNSIGNED_SHORT_5_6_5_REV);
			case "UNSIGNED_SHORT_4_4_4_4" -> Optional.of(UNSIGNED_SHORT_4_4_4_4);
			case "UNSIGNED_SHORT_4_4_4_4_REV" -> Optional.of(UNSIGNED_SHORT_4_4_4_4_REV);
			case "UNSIGNED_SHORT_5_5_5_1" -> Optional.of(UNSIGNED_SHORT_5_5_5_1);
			case "UNSIGNED_SHORT_1_5_5_5_REV" -> Optional.of(UNSIGNED_SHORT_1_5_5_5_REV);
			case "UNSIGNED_INT" -> Optional.of(UNSIGNED_INT);
			case "UNSIGNED_INT_8_8_8_8" -> Optional.of(UNSIGNED_INT_8_8_8_8);
			case "UNSIGNED_INT_8_8_8_8_REV" -> Optional.of(UNSIGNED_INT_8_8_8_8_REV);
			case "UNSIGNED_INT_10_10_10_2" -> Optional.of(UNSIGNED_INT_10_10_10_2);
			case "UNSIGNED_INT_2_10_10_10_REV" -> Optional.of(UNSIGNED_INT_2_10_10_10_REV);
			case "UNSIGNED_INT_10F_11F_11F_REV" -> Optional.of(UNSIGNED_INT_10F_11F_11F_REV);
			case "UNSIGNED_INT_5_9_9_9_REV" -> Optional.of(UNSIGNED_INT_5_9_9_9_REV);
			default -> Optional.empty();
		};
	}

	public int getGlFormat() {
		return glFormat;
	}

	public GlVersion getMinimumGlVersion() {
		return minimumGlVersion;
	}
}
