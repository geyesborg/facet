package org.soutalab.facet.shader.transform.parameter;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.transform.Patch;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;

public class ComputeParameters extends TextureStageParameters {
	// WARNING: adding new fields requires updating hashCode and equals methods!

	public ComputeParameters(Patch patch, TextureStage stage, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		super(patch, stage, textureMap);
	}

	@Override
	public Parameters snapshot() {
		// Must stay a ComputeParameters: equality is class-exact, so a
		// TextureStageParameters snapshot would never match a compute lookup.
		ComputeParameters copy = new ComputeParameters(patch, getTextureStage(), copyTextureMap());
		copy.type = type;
		return copy;
	}

	@Override
	public AlphaTest getAlphaTest() {
		return AlphaTest.ALWAYS;
	}

	// since this class has no fields, hashCode() and equals() are inherited from
	// TextureStageParameters
}
