package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import lombok.Getter;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.joml.Vector4f;

import java.util.Optional;

public class PackShadowDirectives {
	public static final int MAX_SHADOW_COLOR_BUFFERS_IRIS = 8;
	public static final int MAX_SHADOW_COLOR_BUFFERS_OF = 2;

	private final OptionalBoolean shadowEnabled;

	private int resolution;
	// Use a boxed form so we can use null to indicate that there is not an FOV specified.
	private Float fov;
	private float distance;
	private float voxelDistance;
	private float distanceRenderMul;
	private float entityShadowDistanceMul;
	private boolean explicitRenderDistance;
	private float intervalSize;

	private final boolean shouldRenderTerrain;
	private final boolean shouldRenderTranslucent;
	private final boolean shouldRenderEntities;
	private final boolean shouldRenderPlayer;
	private final boolean shouldRenderBlockEntities;
	private final boolean shouldRenderLightBlockEntities;
	private final boolean safeZoneRequested;
	private final OptionalBoolean dhShadowEnabled;
	private float nearPlane, farPlane;

	private final ImmutableList<DepthSamplingSettings> depthSamplingSettings;
	private final ImmutableList<SamplingSettings> colorSamplingSettings;

	public PackShadowDirectives(ShaderProperties properties) {
		// By default, the shadow map has a resolution of 1024x1024. It's recommended to increase this for better
		// quality.
		this.resolution = 1024;

		// By default, shadows do not use FOV, and instead use an orthographic projection controlled by shadowDistance
		//
		// If FOV is defined, shadows will use a perspective projection controlled by the FOV, and shadowDistance will
		// be disregarded for the purposes of creating the projection matrix. However, it will still be used to figure
		// out the render distance for shadows if shadowRenderDistanceMul is greater than zero.
		this.fov = null;

		// By default, an orthographic projection with a half plane of 160 meters is used, corresponding to a render
		// distance of 10 chunks.
		//
		// It's recommended for shader pack authors to lower this setting to meet their needs in addition to setting
		// shadowRenderDistanceMul to a nonzero value, since having a high shadow render distance will impact
		// performance quite heavily on most systems.
		this.distance = 160.0f;
		this.nearPlane = 0.05f;
		this.farPlane = 256.0f;
		this.voxelDistance = 0.0f;

		// By default, shadows are not culled based on distance from the player. However, pack authors may
		// enable this by setting shadowRenderDistanceMul to a nonzero value.
		//
		// Culling shadows based on the shadow matrices is often infeasible because shader packs frequently
		// employ non-linear transformations that end up fitting more far away chunks into the shadow map,
		// as well as giving higher detail to close up chunks.
		//
		// However, Iris does still does cull shadows whenever it can - but, it does so by analyzing
		// whether or not shadows can possibly be cast into the player's view, instead of just checking
		// the shadow matrices.
		this.distanceRenderMul = -1.0f;
		this.entityShadowDistanceMul = 1.0f;
		this.explicitRenderDistance = false;

		// By default, a shadow interval size of 2 meters is used. This means that the shadow camera will be snapped to
		// a grid where each grid cell is 2 meters by 2 meters by 2 meters, and it will only move either when the sun /
		// moon move, or when the player camera moves into a different grid cell.
		this.intervalSize = 2.0f;

		this.shouldRenderTerrain = properties.getShadowTerrain().orElse(true);
		this.shouldRenderTranslucent = properties.getShadowTranslucent().orElse(true);
		this.shouldRenderEntities = properties.getShadowEntities().orElse(true);
		this.shouldRenderPlayer = properties.getShadowPlayer().orElse(false);
		this.shouldRenderBlockEntities = properties.getShadowBlockEntities().orElse(true);
		this.shouldRenderLightBlockEntities = properties.getShadowLightBlockEntities().orElse(false);
		this.safeZoneRequested = properties.isShadowSafeZoneRequested();
		this.shadowEnabled = properties.getShadowEnabled();
		this.dhShadowEnabled = properties.getDhShadowEnabled();

		this.depthSamplingSettings = ImmutableList.of(new DepthSamplingSettings(), new DepthSamplingSettings());

		ImmutableList.Builder<SamplingSettings> colorSamplingSettings = ImmutableList.builder();

		for (int i = 0; i < MAX_SHADOW_COLOR_BUFFERS_IRIS; i++) {
			colorSamplingSettings.add(new SamplingSettings());
		}

		this.colorSamplingSettings = colorSamplingSettings.build();
	}

	public PackShadowDirectives(PackShadowDirectives shadowDirectives) {
		this.resolution = shadowDirectives.resolution;
		this.fov = shadowDirectives.fov;
		this.distance = shadowDirectives.distance;
		this.nearPlane = shadowDirectives.nearPlane;
		this.farPlane = shadowDirectives.farPlane;
		this.voxelDistance = shadowDirectives.voxelDistance;
		this.distanceRenderMul = shadowDirectives.distanceRenderMul;
		this.entityShadowDistanceMul = shadowDirectives.entityShadowDistanceMul;
		this.explicitRenderDistance = shadowDirectives.explicitRenderDistance;
		this.intervalSize = shadowDirectives.intervalSize;
		this.shouldRenderTerrain = shadowDirectives.shouldRenderTerrain;
		this.shouldRenderTranslucent = shadowDirectives.shouldRenderTranslucent;
		this.shouldRenderEntities = shadowDirectives.shouldRenderEntities;
		this.shouldRenderPlayer = shadowDirectives.shouldRenderPlayer;
		this.shouldRenderBlockEntities = shadowDirectives.shouldRenderBlockEntities;
		this.shouldRenderLightBlockEntities = shadowDirectives.shouldRenderLightBlockEntities;
		this.safeZoneRequested = shadowDirectives.safeZoneRequested;
		this.depthSamplingSettings = shadowDirectives.depthSamplingSettings;
		this.colorSamplingSettings = shadowDirectives.colorSamplingSettings;
		this.shadowEnabled = shadowDirectives.shadowEnabled;
		this.dhShadowEnabled = shadowDirectives.dhShadowEnabled;
	}

	public int getResolution() {
		return resolution;
	}

	public Float getFov() {
		return fov;
	}

	public float getDistance() {
		return distance;
	}

	public float getNearPlane() {
		return nearPlane;
	}

	public float getFarPlane() {
		return farPlane;
	}

	public OptionalBoolean isDhShadowEnabled() {
		return dhShadowEnabled;
	}

	public float getVoxelDistance() {
		return voxelDistance;
	}

	/**
	 * Whether the pack's {@code shadow.culling} grammar asked for the safe
	 * zone ({@code reversed} / {@code safe_zone} / {@code false}): the
	 * compiler then arms the unified culling pass's safe-zone radius with
	 * {@link #getVoxelDistance()}.
	 */
	public boolean isSafeZoneRequested() {
		return safeZoneRequested;
	}

	public float getDistanceRenderMul() {
		return distanceRenderMul;
	}

	public float getEntityShadowDistanceMul() {
		return entityShadowDistanceMul;
	}

	public boolean isDistanceRenderMulExplicit() {
		return explicitRenderDistance;
	}

	public float getIntervalSize() {
		return intervalSize;
	}

	public boolean shouldRenderTerrain() {
		return shouldRenderTerrain;
	}

	public boolean shouldRenderTranslucent() {
		return shouldRenderTranslucent;
	}

	public boolean shouldRenderEntities() {
		return shouldRenderEntities;
	}

	public boolean shouldRenderPlayer() {
		return shouldRenderPlayer;
	}

	public boolean shouldRenderBlockEntities() {
		return shouldRenderBlockEntities;
	}

	/** Whether the pass still renders the block entities whose block emits light, when the full set is off. */
	public boolean shouldRenderLightBlockEntities() {
		return shouldRenderLightBlockEntities;
	}

    public OptionalBoolean isShadowEnabled() {
		return shadowEnabled;
	}

	public ImmutableList<DepthSamplingSettings> getDepthSamplingSettings() {
		return depthSamplingSettings;
	}

	public ImmutableList<SamplingSettings> getColorSamplingSettings() {
		return colorSamplingSettings;
	}

	public void acceptDirectives(DirectiveHolder directives) {
		directives.acceptCommentIntDirective("SHADOWRES", resolution -> this.resolution = resolution);
		directives.acceptConstIntDirective("shadowMapResolution", resolution -> this.resolution = resolution);

		directives.acceptCommentFloatDirective("SHADOWFOV", fov -> this.fov = fov);
		directives.acceptConstFloatDirective("shadowMapFov", fov -> this.fov = fov);

		directives.acceptCommentFloatDirective("SHADOWHPL", distance -> this.distance = distance);
		directives.acceptConstFloatDirective("shadowDistance", distance -> this.distance = distance);
		directives.acceptConstFloatDirective("shadowNearPlane", nearPlane -> this.nearPlane = nearPlane);
		directives.acceptConstFloatDirective("shadowFarPlane", farPlane -> this.farPlane = farPlane);
		directives.acceptConstFloatDirective("entityShadowDistanceMul", distance -> this.entityShadowDistanceMul = distance);

		directives.acceptConstFloatDirective("shadowDistanceRenderMul", distanceRenderMul -> {
			this.distanceRenderMul = distanceRenderMul;
			this.explicitRenderDistance = true;
		});

		directives.acceptConstFloatDirective("shadowIntervalSize",
				intervalSize -> this.intervalSize = intervalSize);

		directives.acceptConstFloatDirective("voxelDistance", distance -> this.voxelDistance = distance);

		acceptHardwareFilteringSettings(directives, depthSamplingSettings);
		acceptDepthMipmapSettings(directives, depthSamplingSettings);
		acceptColorMipmapSettings(directives, colorSamplingSettings);
		acceptDepthFilteringSettings(directives, depthSamplingSettings);
		acceptColorFilteringSettings(directives, colorSamplingSettings);
		acceptBufferDirectives(directives, colorSamplingSettings);
	}

	/**
	 * Handles shadowHardwareFiltering* directives
	 */
	private static void acceptHardwareFilteringSettings(DirectiveHolder directives, ImmutableList<DepthSamplingSettings> samplers) {
		// Get the default base value for the hardware filtering setting
		directives.acceptConstBooleanDirective("shadowHardwareFiltering", hardwareFiltering -> {
			for (DepthSamplingSettings samplerSettings : samplers) {
				samplerSettings.setHardwareFilteringBase(hardwareFiltering);
			}
		});

		// Find any per-sampler overrides for the hardware filtering setting
		for (int i = 0; i < samplers.size(); i++) {
			String name = "shadowHardwareFiltering" + i;

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setHardwareFiltering);
		}
	}

	private static void acceptDepthMipmapSettings(DirectiveHolder directives, ImmutableList<DepthSamplingSettings> samplers) {
		// Get the default base value for the shadow depth mipmap setting
		directives.acceptConstBooleanDirective("generateShadowMipmap", mipmap -> {
			for (SamplingSettings samplerSettings : samplers) {
				samplerSettings.setMipmapBase(mipmap);
			}
		});

		// Find any per-sampler overrides for the shadow depth mipmap setting

		// Legacy override option: shadowtexMipmap, an alias for shadowtex0Mipmap
		if (samplers.size() >= 1) {
			directives.acceptConstBooleanDirective("shadowtexMipmap", samplers.get(0)::setMipmap);
		}

		// Standard override option: shadowtex0Mipmap and shadowtex1Mipmap
		for (int i = 0; i < samplers.size(); i++) {
			String name = "shadowtex" + i + "Mipmap";

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setMipmap);
		}
	}

	private static void acceptColorMipmapSettings(DirectiveHolder directives, ImmutableList<SamplingSettings> samplers) {
		// Get the default base value for the shadow color mipmap setting
		directives.acceptConstBooleanDirective("generateShadowColorMipmap", mipmap -> {
			for (SamplingSettings samplerSettings : samplers) {
				samplerSettings.setMipmapBase(mipmap);
			}
		});

		// Singular alias for shadowcolor0Mipmap, mirroring shadowtexMipmap
		// on the depth side; it is a per-sampler override for sampler 0, so
		// it survives a later generateShadowColorMipmap base like the
		// numbered spelling does.
		if (samplers.size() >= 1) {
			directives.acceptConstBooleanDirective("shadowcolorMipmap", samplers.get(0)::setMipmap);
			directives.acceptConstBooleanDirective("shadowColorMipmap", samplers.get(0)::setMipmap);
		}

		// Find any per-sampler overrides for the shadow color mipmap setting
		for (int i = 0; i < samplers.size(); i++) {
			String name = "shadowcolor" + i + "Mipmap";
			directives.acceptConstBooleanDirective(name, samplers.get(i)::setMipmap);

			name = "shadowColor" + i + "Mipmap";
			directives.acceptConstBooleanDirective(name, samplers.get(i)::setMipmap);
		}
	}

	private static void acceptDepthFilteringSettings(DirectiveHolder directives, ImmutableList<DepthSamplingSettings> samplers) {
		if (samplers.size() >= 1) {
			directives.acceptConstBooleanDirective("shadowtexNearest", samplers.get(0)::setNearest);
		}

		for (int i = 0; i < samplers.size(); i++) {
			String name = "shadowtex" + i + "Nearest";

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setNearest);

			name = "shadow" + i + "MinMagNearest";

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setNearest);
		}
	}

	private static void acceptColorFilteringSettings(DirectiveHolder directives, ImmutableList<SamplingSettings> samplers) {
		// Singular alias for shadowcolor0Nearest, mirroring shadowtexNearest
		// on the depth side.
		if (samplers.size() >= 1) {
			directives.acceptConstBooleanDirective("shadowcolorNearest", samplers.get(0)::setNearest);
			directives.acceptConstBooleanDirective("shadowColorNearest", samplers.get(0)::setNearest);
		}

		for (int i = 0; i < samplers.size(); i++) {
			String name = "shadowcolor" + i + "Nearest";

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setNearest);

			name = "shadowColor" + i + "Nearest";

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setNearest);

			name = "shadowColor" + i + "MinMagNearest";

			directives.acceptConstBooleanDirective(name, samplers.get(i)::setNearest);
		}
	}

	private void acceptBufferDirectives(DirectiveHolder directives, ImmutableList<SamplingSettings> settings) {
		for (int i = 0; i < settings.size(); i++) {
			String bufferName = "shadowcolor" + i;
			int finalI = i;
			directives.acceptConstStringDirective(bufferName + "Format", format -> {
				Optional<InternalTextureFormat> internalFormat = InternalTextureFormat.fromString(format);

				if (internalFormat.isPresent()) {
					settings.get(finalI).setFormat(internalFormat.get());
				} else {
					ShaderLogger.LOGGER.warn("Unrecognized internal texture format " + format + " specified for " + bufferName + "Format, ignoring.");
				}
			});

			// TODO: Only for composite and deferred
			directives.acceptConstBooleanDirective(bufferName + "Clear",
				shouldClear -> settings.get(finalI).setClear(shouldClear));

			// TODO: Only for composite, deferred, and final

			// Note: This is still relevant even if shouldClear is false,
			// since this will be the initial color of the buffer.
			directives.acceptConstVec4Directive(bufferName + "ClearColor",
				clearColor -> settings.get(finalI).setClearColor(clearColor));
		}
	}

	@Override
	public String toString() {
		return "PackShadowDirectives{" +
				"resolution=" + resolution +
				", fov=" + fov +
				", distance=" + distance +
				", distanceRenderMul=" + distanceRenderMul +
				", entityDistanceRenderMul=" + entityShadowDistanceMul +
				", intervalSize=" + intervalSize +
				", depthSamplingSettings=" + depthSamplingSettings +
				", colorSamplingSettings=" + colorSamplingSettings +
				'}';
	}

	public static class SamplingSettings {
		/**
		 * Whether mipmaps should be generated before sampling. Disabled by default.
		 */
		private boolean mipmap;
		private boolean mipmapOverridden;

		/**
		 * Whether nearest texture filtering should be used in place of linear filtering. By default, linear filtering
		 * is used, which applies some blur, but if this is not desired behavior, nearest filtering can be used.
		 */
		private boolean nearest;

		/**
		 * Whether to clear the buffer every frame.
		 */
		private boolean clear;

		/**
		 * The color to clear the buffer to. If {@code clear} is false, this has no effect.
		 */
		private Vector4f clearColor;

		/**
		 * The internal format to use for the color buffer.
		 */
		private InternalTextureFormat format;

		public SamplingSettings() {
			mipmap = false;
			nearest = false;
			clear = true;
			clearColor = new Vector4f(1.0F);
			format = InternalTextureFormat.RGBA;
		}

		/** Per-sampler override ({@code shadowtex<i>Mipmap} / {@code shadowcolor<i>Mipmap}). */
		protected void setMipmap(boolean mipmap) {
			this.mipmap = mipmap;
			this.mipmapOverridden = true;
		}

		/**
		 * Base value ({@code generateShadowMipmap} / {@code generateShadowColorMipmap}):
		 * applies only where no per-sampler override was declared, so the override
		 * survives regardless of which program file declares the base value first.
		 */
		protected void setMipmapBase(boolean mipmap) {
			if (!this.mipmapOverridden) {
				this.mipmap = mipmap;
			}
		}

		protected void setNearest(boolean nearest) {
			this.nearest = nearest;
		}

		protected void setClear(boolean clear) {
			this.clear = clear;
		}

		protected void setClearColor(Vector4f clearColor) {
			this.clearColor = clearColor;
		}

		protected void setFormat(InternalTextureFormat format) {
			this.format = format;
		}

		public boolean getMipmap() {
			return this.mipmap;
		}

		public boolean getNearest() {
			return this.nearest;
		}

		public boolean getClear() {
			return clear;
		}

		public Vector4f getClearColor() {
			return clearColor;
		}

		public InternalTextureFormat getFormat() {
			return this.format;
		}

		@Override
		public String toString() {
			return "SamplingSettings{" +
					"mipmap=" + mipmap +
					", nearest=" + nearest +
					", clear=" + clear +
					", clearColor=" + clearColor +
					", format=" + format.name() +
					'}';
		}
	}

	public static class DepthSamplingSettings extends SamplingSettings {
		private boolean hardwareFiltering;
		private boolean hardwareFilteringSpecified;
		private boolean hardwareFilteringOverridden;

		public DepthSamplingSettings() {
			hardwareFiltering = false;
		}

		/** Per-sampler override ({@code shadowHardwareFiltering<i>}). */
		private void setHardwareFiltering(boolean hardwareFiltering) {
			this.hardwareFiltering = hardwareFiltering;
			this.hardwareFilteringSpecified = true;
			this.hardwareFilteringOverridden = true;
		}

		/**
		 * Base value ({@code shadowHardwareFiltering}): applies only where no
		 * per-sampler override was declared, so the override survives regardless
		 * of which program file declares the base value first.
		 */
		private void setHardwareFilteringBase(boolean hardwareFiltering) {
			this.hardwareFilteringSpecified = true;
			if (!this.hardwareFilteringOverridden) {
				this.hardwareFiltering = hardwareFiltering;
			}
		}

		public boolean getHardwareFiltering() {
			return hardwareFiltering;
		}

		/**
		 * Whether any {@code shadowHardwareFiltering*} directive actually named a
		 * value. The field's own default (false) is the Iris parse shape, but it
		 * cannot tell "the pack declared false" from "the pack never declared
		 * it" - and the two read differently at the sampler seat: a declared
		 * false disables hardware filtering, while an undeclared pack keeps the
		 * engine's filtered default form. The compiler reads this flag to tell
		 * them apart.
		 */
		public boolean isHardwareFilteringSpecified() {
			return hardwareFilteringSpecified;
		}

		@Override
		public String toString() {
			return "DepthSamplingSettings{" +
					"mipmap=" + getMipmap() +
					", nearest=" + getNearest() +
					", hardwareFiltering=" + hardwareFiltering +
					'}';
		}
	}
}
