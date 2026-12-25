package org.soutalab.facet.shader.transform;

import org.soutalab.facet.shader.model.ShaderType;

import java.util.List;

public enum PatchShaderType {
	VERTEX(ShaderType.VERTEX),
	GEOMETRY(ShaderType.GEOMETRY),
	TESS_CONTROL(ShaderType.TESSELATION_CONTROL),
	TESS_EVAL(ShaderType.TESSELATION_EVAL),
	FRAGMENT(ShaderType.FRAGMENT),
	COMPUTE(ShaderType.COMPUTE);

	/**
	 * Every stage in declaration order, frozen: the sole reader
	 * ({@code ShaderTransformer.transformInternal}) iterates this table to
	 * visit the stages a pack supplied, so a holder rewriting an entry of
	 * the old public array would silently reorder or drop a stage for
	 * every later transform. {@code List.of} keeps the same iteration
	 * order and refuses writes.
	 */
	public static final List<PatchShaderType> VALUES = List.of(
			VERTEX, GEOMETRY, TESS_CONTROL, TESS_EVAL, FRAGMENT, COMPUTE);

	public final ShaderType glShaderType;

	private PatchShaderType(ShaderType glShaderType) {
		this.glShaderType = glShaderType;
	}

	public static PatchShaderType[] fromGlShaderType(ShaderType glShaderType) {
        return switch (glShaderType) {
            case VERTEX -> new PatchShaderType[] { VERTEX };
            case GEOMETRY -> new PatchShaderType[] { GEOMETRY };
            case TESSELATION_CONTROL -> new PatchShaderType[] { TESS_CONTROL };
            case TESSELATION_EVAL -> new PatchShaderType[] { TESS_EVAL };
            case FRAGMENT -> new PatchShaderType[] { FRAGMENT };
            case COMPUTE -> new PatchShaderType[] { COMPUTE };
        };
	}
}
