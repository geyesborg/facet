package org.soutalab.facet.shader.shaderpack.loading;

import org.soutalab.facet.shader.model.GlBlendState;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.AlphaTestFunction;
import org.soutalab.facet.shader.model.AlphaTestOverride;
import org.soutalab.facet.shader.model.BlendModeOverride;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.lwjgl.opengl.GL11;

import java.util.Objects;
import java.util.Optional;

public enum ProgramId {
	Shadow(ProgramGroup.Shadow, ""),
	ShadowSolid(ProgramGroup.Shadow, "solid", Shadow),
	ShadowCutout(ProgramGroup.Shadow, "cutout", Shadow),
	ShadowWater(ProgramGroup.Shadow, "water", Shadow, BlendModeOverride.OFF),

	Basic(ProgramGroup.Gbuffers, "basic"),
	Line(ProgramGroup.Gbuffers, "line", Basic),

	Textured(ProgramGroup.Gbuffers, "textured", Basic),
	TexturedLit(ProgramGroup.Gbuffers, "textured_lit", Textured),
	SkyBasic(ProgramGroup.Gbuffers, "skybasic", Basic),
	// The celestial quads' canonical state is vanilla RenderGlobal.renderSky's
	// bracket: tryBlendFuncSeparate(SRC_ALPHA, ONE, ONE, ZERO), additive. The
	// sun and moon textures carry no alpha at all (sun.png / moon_phases.png
	// are RGB with a near-black ground), so the ground disappears only under
	// additive blending; under the classic alpha blend it overwrites the sky
	// as a dark plate around the sun (item 6-継, q-facet-v040-1095). Packs
	// such as BSL declare no blend for gbuffers_skytextured and rely on the
	// game's state flowing through, as with the glint and spider eyes below.
	SkyTextured(ProgramGroup.Gbuffers, "skytextured", Textured,
		new BlendModeOverride(new GlBlendState(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO))),
	Clouds(ProgramGroup.Gbuffers, "clouds", Textured),

	Terrain(ProgramGroup.Gbuffers, "terrain", TexturedLit),
	TerrainSolid(ProgramGroup.Gbuffers, "terrain_solid", Terrain),
	TerrainCutoutMip(ProgramGroup.Gbuffers, "terrain_cutout_mip", Terrain),
	TerrainCutout(ProgramGroup.Gbuffers, "terrain_cutout", Terrain),
	// The crack overlay's canonical state is vanilla RenderGlobal's
	// preRenderDamagedBlocks bracket: glBlendFunc(DST_COLOR, SRC_COLOR), the
	// multiply blend under which the destroy-stage sprite's white ground
	// passes through and only its dark cracks darken the block. The colour
	// factors keep that multiply form; the alpha factors are ONE/ZERO so the
	// overlay writes the sprite's own alpha instead of multiplying the
	// destination alpha by it (q-facet-v040-0745). Without the built-in the
	// program fell back to the opaque default and the overlay painted the
	// block solid white under packs such as BSL that declare no blend for
	// gbuffers_damagedblock (q-facet-v040-0722). The same bracket also sets
	// alphaFunc(GREATER, 0.1F), carried here as the alpha-test default.
	DamagedBlock(ProgramGroup.Gbuffers, "damagedblock", Terrain,
		new BlendModeOverride(new GlBlendState(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ZERO)),
		new AlphaTestOverride(new AlphaTest(AlphaTestFunction.GREATER, 0.1F))),

	Block(ProgramGroup.Gbuffers, "block", Terrain),
	BlockTrans(ProgramGroup.Gbuffers, "block_translucent", Block),
	BeaconBeam(ProgramGroup.Gbuffers, "beaconbeam", Textured),
	Item(ProgramGroup.Gbuffers, "item", TexturedLit),

	Entities(ProgramGroup.Gbuffers, "entities", TexturedLit),
	EntitiesTrans(ProgramGroup.Gbuffers, "entities_translucent", Entities),
	EntitiesGlowing(ProgramGroup.Gbuffers, "entities_glowing", Entities),
	Particles(ProgramGroup.Gbuffers, "particles", TexturedLit),
	ParticlesTrans(ProgramGroup.Gbuffers, "particles_translucent", Particles),
	// The glint's canonical state is vanilla LayerArmorBase.renderGlint's:
	// blendFuncSeparate(SRC_COLOR, ONE, ONE, ZERO) with depthFunc EQUAL (the
	// depth-write half of the state is the compiler's depth-write rule).
	ArmorGlint(ProgramGroup.Gbuffers, "armor_glint", Textured,
		new BlendModeOverride(new GlBlendState(GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO)),
		null,
		DepthCompareOp.EQUAL),
	// The eyes layer replays the body's own model at the body's own depth, under
	// the game's GL_LEQUAL: a strict comparison rejects every pixel of it.
	SpiderEyes(ProgramGroup.Gbuffers, "spidereyes", Textured,
		new BlendModeOverride(new GlBlendState(GL11.GL_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE)),
		new AlphaTestOverride(new AlphaTest(AlphaTestFunction.GREATER, 0.0001F)),
		DepthCompareOp.LESS_OR_EQUAL),

	Hand(ProgramGroup.Gbuffers, "hand", TexturedLit),
	Weather(ProgramGroup.Gbuffers, "weather", TexturedLit),
	Water(ProgramGroup.Gbuffers, "water", Terrain),
	HandWater(ProgramGroup.Gbuffers, "hand_water", Hand),
	DhTerrain(ProgramGroup.Dh, "terrain"),
	DhWater(ProgramGroup.Dh, "water", DhTerrain),
	DhGeneric(ProgramGroup.Dh, "generic", DhTerrain),
	DhShadow(ProgramGroup.Dh, "shadow"),

	Final(ProgramGroup.Final, ""),
	;

	private final ProgramGroup group;
	private final String sourceName;
	private final ProgramId fallback;
	private final BlendModeOverride defaultBlendOverride;
	private final AlphaTestOverride defaultAlphaTestOverride;
	private final DepthCompareOp defaultDepthCompareOp;

	ProgramId(ProgramGroup group, String name) {
		this.group = group;
		this.sourceName = name.isEmpty() ? group.getBaseName() : group.getBaseName() + "_" + name;
		this.fallback = null;
		this.defaultBlendOverride = null;
		this.defaultAlphaTestOverride = null;
		this.defaultDepthCompareOp = null;
	}

	ProgramId(ProgramGroup group, String name, ProgramId fallback) {
		this.group = group;
		this.sourceName = name.isEmpty() ? group.getBaseName() : group.getBaseName() + "_" + name;
		this.fallback = Objects.requireNonNull(fallback);
		this.defaultBlendOverride = null;
		this.defaultAlphaTestOverride = null;
		this.defaultDepthCompareOp = null;
	}

	ProgramId(ProgramGroup group, String name, ProgramId fallback, BlendModeOverride defaultBlendOverride) {
		this.group = group;
		this.sourceName = name.isEmpty() ? group.getBaseName() : group.getBaseName() + "_" + name;
		this.fallback = Objects.requireNonNull(fallback);
		this.defaultBlendOverride = defaultBlendOverride;
		this.defaultAlphaTestOverride = null;
		this.defaultDepthCompareOp = null;
	}

	ProgramId(ProgramGroup group, String name, ProgramId fallback, BlendModeOverride defaultBlendOverride, AlphaTestOverride defaultAlphaTestOverride) {
		this.group = group;
		this.sourceName = name.isEmpty() ? group.getBaseName() : group.getBaseName() + "_" + name;
		this.fallback = Objects.requireNonNull(fallback);
		this.defaultBlendOverride = defaultBlendOverride;
		this.defaultAlphaTestOverride = defaultAlphaTestOverride;
		this.defaultDepthCompareOp = null;
	}

	ProgramId(ProgramGroup group, String name, ProgramId fallback, BlendModeOverride defaultBlendOverride, AlphaTestOverride defaultAlphaTestOverride, DepthCompareOp defaultDepthCompareOp) {
		this.group = group;
		this.sourceName = name.isEmpty() ? group.getBaseName() : group.getBaseName() + "_" + name;
		this.fallback = Objects.requireNonNull(fallback);
		this.defaultBlendOverride = defaultBlendOverride;
		this.defaultAlphaTestOverride = defaultAlphaTestOverride;
		this.defaultDepthCompareOp = defaultDepthCompareOp;
	}

	public ProgramGroup getGroup() {
		return group;
	}

	public String getSourceName() {
		return sourceName;
	}

	public Optional<ProgramId> getFallback() {
		return Optional.ofNullable(fallback);
	}

	public BlendModeOverride getBlendModeOverride() {
		return defaultBlendOverride;
	}

	public AlphaTestOverride getDefaultAlphaTestOverride() {
		return defaultAlphaTestOverride;
	}

	/**
	 * The depth comparison this program's draws are tested with when the pack
	 * declares nothing of its own, or null when the program carries no built-in
	 * default (the compiler then resolves {@link DepthCompareOp#DEFAULT}). The
	 * declared defaults are the armor glint's - vanilla {@code LayerArmorBase}
	 * draws it with {@code depthFunc(514)} (GL_EQUAL) against the armor's own
	 * depth - and the eyes layers', drawn over the body under the game's
	 * GL_LEQUAL. No pack declaration expresses that state - in the GL engines
	 * it simply flows through from the game.
	 */
	public DepthCompareOp getDefaultDepthCompareOp() {
		return defaultDepthCompareOp;
	}
}
