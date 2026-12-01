package org.soutalab.facet.shader.transform.parameter;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.ShaderType;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.transform.Patch;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;

public abstract class Parameters {
	public final Patch patch;
	private final Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap;
	public ShaderType type;
	// WARNING: adding new fields requires updating hashCode, equals and snapshot methods!

	public Parameters(Patch patch, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
		this.patch = patch;
		this.textureMap = textureMap;
	}

	public AlphaTest getAlphaTest() {
		return AlphaTest.ALWAYS;
	}

	public abstract TextureStage getTextureStage();

	public Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> getTextureMap() {
		return textureMap;
	}

	/**
	 * A frozen copy of this parameter set, for use as a hash key (the transform
	 * cache's key): every field {@link #equals(Object)} and {@link #hashCode()}
	 * read is carried over - the texture map defensively copied - so later
	 * mutation of this instance cannot move the copy's hash or equality after
	 * the copy has been stored. The mutation hazard is real: {@code type} is a
	 * scratch field the transformer rewrites per stage while it works on the
	 * caller's instance, and the texture map stays owned by the caller, who may
	 * keep filling it. Implementations must return an instance of their own
	 * class - equality is class-exact, so a snapshot of any other class would
	 * silently separate (or join) the wrong keys.
	 */
	public abstract Parameters snapshot();

	/** The texture map's defensive copy for {@link #snapshot()} (null stays null). */
	protected final Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> copyTextureMap() {
		return textureMap == null ? null : new Object2ObjectOpenHashMap<>(textureMap);
	}

	@Override
	public int hashCode() {
		final int prime = 31;
		int result = 1;
		result = prime * result + ((patch == null) ? 0 : patch.hashCode());
		result = prime * result + ((type == null) ? 0 : type.hashCode());
		result = prime * result + ((textureMap == null) ? 0 : textureMap.hashCode());
		return result;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		final Parameters other = (Parameters) obj;
		if (patch != other.patch)
			return false;
		if (type != other.type)
			return false;
		if (textureMap == null) {
			return other.textureMap == null;
		} else return textureMap.equals(other.textureMap);
	}
}
