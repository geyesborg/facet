package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.model.BufferBlendingSupport;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.util.List;
import java.util.Map;

/** Finds attachment blend settings hidden behind newer pack version checks. */
interface IrisEraBufferBlendAdopter {
	int IRIS_ERA_MC_VERSION = 11800;

	/** Returns extra attachment settings in pack order, with precedence given to the regular evaluation. */
	List<BufferBlendDirective> adopt(String contents, ShaderPackOptions options, Iterable<StringPair> environmentDefines,
									 Map<String, ? extends List<BufferBlendInformation>> configured);

	static IrisEraBufferBlendAdopter create(BufferBlendingSupport bufferBlendingSupport) {
		return new IrisEraBufferBlendAdopterImpl(bufferBlendingSupport);
	}
}
