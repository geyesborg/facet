/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.transform.parameter;

import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;
import org.soutalab.facet.shader.transform.Patch;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;

/**
 * Parameters for transforming terrain shader programs against Facet's native
 * 16 B PackedAxisQuad / 64 B GeneralQuad + 2 B mc_Entity vertex layout.
 */
public class FacetTerrainParameters extends Parameters {

    /**
     * Which quad stream the transformed vertex shader pulls from (Method A, diagnosis
     * T0-2): one draw call carries one stream, so each terrain kind is transformed twice,
     * once per stream, and the draw stage binds the variant matching each run.
     */
    public enum Stream {
        AXIS,
        GENERAL
    }

    private final Stream stream;

    public FacetTerrainParameters(Patch patch) {
        this(patch, null, Stream.AXIS);
    }

    public FacetTerrainParameters(Patch patch, Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap) {
        this(patch, textureMap, Stream.AXIS);
    }

    public FacetTerrainParameters(Patch patch,
                                    Object2ObjectMap<Tri<String, TextureType, TextureStage>, String> textureMap,
                                    Stream stream) {
        super(patch, textureMap);
        this.stream = stream == null ? Stream.AXIS : stream;
    }

    /** The quad stream the vertex transformation targets. */
    public Stream stream() {
        return stream;
    }

    @Override
    public Parameters snapshot() {
        FacetTerrainParameters copy = new FacetTerrainParameters(patch, copyTextureMap(), stream);
        copy.type = type;
        return copy;
    }

    // The transform cache keys on the parameters (Parameters' own warning: new
    // fields must join equals/hashCode) - without the stream, the axis and general
    // transforms of one source would collide and the second would silently reuse
    // the first's output.
    @Override
    public int hashCode() {
        return 31 * super.hashCode() + stream.hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!super.equals(obj) || !(obj instanceof FacetTerrainParameters other)) {
            return false;
        }
        return stream == other.stream;
    }

    @Override
    public TextureStage getTextureStage() {
        return TextureStage.GBUFFERS_AND_SHADOW;
    }
}
