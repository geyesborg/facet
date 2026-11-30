package org.soutalab.celtium.shader.transform;


import org.soutalab.celtium.shader.model.ShaderType;
import org.soutalab.celtium.shader.transform.parameter.AttributeParameters;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;

import java.util.HashMap;
import java.util.Map;

/**
 * Implements AttributeShaderTransformer using glsl-transformer AST
 * transformation methods.
 */
class AttributeTransformer {
	public static void transform(Transformer transformer, AttributeParameters parameters, int version) {
		// Always core profile — minimum GLSL version is 330 (see ShaderTransformer.getStageMinimumVersion)
		CommonTransformer.transform(transformer, parameters, true, version);

		// Entity ID and overlay color patching (uniform path)
		EntityPatcher.patchEntityId(transformer, parameters);
		EntityPatcher.patchOverlayColor(transformer, parameters);

		transformCore(transformer, parameters);
	}

	private static void transformCore(Transformer transformer, AttributeParameters parameters) {
		final boolean instancedVertex = parameters.type == ShaderType.VERTEX && parameters.instancing != ShaderInstancing.NONE;
		final boolean cubeVertex = instancedVertex && parameters.instancing == ShaderInstancing.CUBE;
		final boolean particleVertex = instancedVertex && parameters.instancing == ShaderInstancing.PARTICLE;
		final boolean weatherVertex = instancedVertex && parameters.instancing == ShaderInstancing.WEATHER;
		CoreTransformHelper.injectMatrixUniforms(transformer, instancedVertex ? parameters.instancing : ShaderInstancing.NONE);

		if (parameters.type == ShaderType.VERTEX) {
			if (particleVertex || weatherVertex) {
				// The quad layouts have no normal attribute.
				transformer.injectVariable(weatherVertex
					? "const vec3 iris_Normal = vec3(0.0, 1.0, 0.0);"
					: "const vec3 iris_Normal = vec3(0.0, 0.0, 1.0);");
				transformer.injectVariable("uniform vec4 iris_ColorModulator;");
				transformer.replaceExpression("gl_Color", "(iris_Color * iris_ColorModulator)");
			} else {
				transformer.injectVariable("layout(location = 0) in vec4 iris_Vertex;");
				// The cube layout carries its own texture net; the per-instance head replaces the lightmap.
				transformer.injectVariable(cubeVertex
					? "vec4 iris_MultiTexCoord0;"
					: "layout(location = 2) in vec4 iris_MultiTexCoord0;");
				transformer.injectVariable(instancedVertex
					? "vec4 iris_MultiTexCoord1;"
					: "layout(location = 3) in vec4 iris_MultiTexCoord1;");
				transformer.injectVariable("layout(location = 4) in vec3 iris_Normal;");
				// Upstream-Iris attribute aliases: packs written against Iris read
				// vaPosition / vaNormal / vaUV0 / vaColor (Complementary's line
				// program is the measured case). The lowering refuses two inputs
				// at one location, so the aliases are rewritten onto the iris_
				// seats as expressions instead of being declared alongside them.
				transformer.replaceExpression("vaPosition", "iris_Vertex.xyz");
				transformer.rename("vaNormal", "iris_Normal");
				if (!cubeVertex) {
					transformer.replaceExpression("vaUV0", "iris_MultiTexCoord0.xy");
				}
				if (instancedVertex) {
					transformer.injectVariable("layout(location = 1) in vec4 iris_Color;");
					transformer.injectVariable("uniform vec4 iris_ColorModulator;");
					transformer.replaceExpression("gl_Color", "(iris_Color * iris_ColorModulator * iris_InstColor)");
					transformer.rename("vaColor", "iris_Color");
				} else if (parameters.inputs.color()) {
					transformer.injectVariable("layout(location = 1) in vec4 iris_Color;");
					transformer.rename("gl_Color", "iris_Color");
					transformer.rename("vaColor", "iris_Color");
				} else {
					transformer.injectVariable("uniform vec4 iris_ColorModulator;");
					transformer.rename("gl_Color", "iris_ColorModulator");
					transformer.replaceExpression("vaColor", "iris_ColorModulator");
				}
			}

			transformer.rename("gl_Vertex", "iris_Vertex");
			transformer.rename("gl_Normal", "iris_Normal");

			// ftransform() = gl_ModelViewProjectionMatrix * gl_Vertex
			transformer.renameFunctionCall("ftransform", "iris_ftransform");
			transformer.injectFunction("vec4 iris_ftransform() { return (iris_ProjectionMatrix * iris_ModelViewMatrix) * iris_Vertex; }");

			// gl_MultiTexCoord1 and gl_MultiTexCoord2 are both lightmap
			if (parameters.inputs.lightmap()) {
				transformer.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");
			}

			Map<String, String> texCoordReplacements = new HashMap<>();
			if (!parameters.inputs.lightmap()) {
				texCoordReplacements.put("gl_MultiTexCoord1", "vec4(240.0, 240.0, 0.0, 1.0)");
				texCoordReplacements.put("gl_MultiTexCoord2", "vec4(240.0, 240.0, 0.0, 1.0)");
			}
			if (!parameters.inputs.texture()) {
				texCoordReplacements.put("gl_MultiTexCoord0", "vec4(240.0, 240.0, 0.0, 1.0)");
			}
			texCoordReplacements.forEach(transformer::replaceExpression);

			// Rename remaining gl_MultiTexCoord references to iris_ versions
			transformer.rename("gl_MultiTexCoord0", "iris_MultiTexCoord0");
			transformer.rename("gl_MultiTexCoord1", "iris_MultiTexCoord1");

			if (transformer.hasVariable("gl_MultiTexCoord3") && !transformer.hasVariable("mc_midTexCoord")) {
				transformer.rename("gl_MultiTexCoord3", "mc_midTexCoord");
				transformer.injectVariable("in vec4 mc_midTexCoord;");
			}

			if (!instancedVertex) {
				pinMidTexCoordLocation(transformer);
			}

			if (instancedVertex) {
				foldConstantAttribute(transformer, "mc_Entity", "-1.0", "vec2(-1.0, -1.0)", "vec3(-1.0, -1.0, 0.0)", "vec4(-1.0, -1.0, 0.0, 1.0)");

				final StringBuilder init = new StringBuilder(256).append("{ ");
				if (particleVertex) {
					// The quad is rebuilt from the instance centre and extent; the corner offset stays
					// in the billboard basis the mesh baked in. Colour, texture rectangle and lightmap
					// all come from the instance as well.
					init.append("iris_Vertex = ").append("vec4(0.0, 0.0, 0.0, 1.0)").append(';');
					init.append(" iris_Color = iris_InstColor;");
					init.append(" iris_MultiTexCoord0 = ").append("vec4(0.0, 0.0, 0.0, 1.0)").append(';');
					init.append(" iris_MultiTexCoord1 = vec4(iris_InstLightmap, 0.0, 1.0);");
					assignMidTexCoord(transformer, init, "vec4((iris_InstUv.x + iris_InstUv.z) * 0.5, (iris_InstUv.y + iris_InstUv.w) * 0.5, 0.0, 1.0)");
				} else if (weatherVertex) {
					// The weather feed contract (Neon ruling, 2026-11-27, plan section 8.3
					// item 7): the prologue reconstructs the precipitation column vertex from
					// the corner, the five per-instance attributes and iris_WeatherParams0..3,
					// with semantics identical to the proven glsm/ffp arrangement, emitted
					// from the transform's own closed helper. It fully initializes
					// iris_Vertex / iris_Color / iris_MultiTexCoord0 / iris_MultiTexCoord1.
					init.append(GlslTransformHelpers.weatherPrologue());
					assignMidTexCoord(transformer, init, "vec4(0.5, 0.5, 0.0, 1.0)");
				} else {
					init.append("iris_ModelViewMatrix = ").append("mat4(1.0)").append(';');
					init.append(" iris_NormalMatrix = ").append("mat3(1.0)").append(';');
					// The inverse is only rebuilt when the pack reads it, matching the uniform path's upload.
					if (transformer.containsCall("iris_ModelViewMatrixInverse")) {
						init.append(" iris_ModelViewMatrixInverse = inverse(iris_ModelViewMatrix);");
					}
					init.append(" iris_MultiTexCoord1 = vec4(").append(cubeVertex ? "iris_InstLightmapScale.xy" : "iris_InstLightmap").append(", 0.0, 1.0);");
					if (cubeVertex) {
						appendCubeTexCoords(transformer, init);
					}
				}
				init.append(" }");
				transformer.prependMain(init.toString());
			}
		}
	}

	/**
	 * Pins {@code mc_midTexCoord} to location 5 - the seat the terrain transform
	 * already assigns it - preserving the declared vector type. An unpinned input
	 * gets whatever location the compiler assigns, and once shaderc strips the
	 * variable's name the Lane 2 repack can no longer tell it from any other
	 * attribute (T0-3); the fixed location is the identity that survives.
	 */
	private static void pinMidTexCoordLocation(Transformer transformer) {
		final int type = transformer.findType("mc_midTexCoord");
		if (type == 0) {
			return;
		}
		final String name = vecName(type);
		if (name == null) {
			return;
		}
		transformer.removeVariable("mc_midTexCoord");
		transformer.injectVariable("layout(location = 5) in " + name + " mc_midTexCoord;");
	}

	private static void appendCubeTexCoords(Transformer transformer, StringBuilder init) {
		init.append(' ').append("");
		init.append(" iris_MultiTexCoord0 = ").append("vec4(0.0, 0.0, 0.0, 1.0)").append(';');

		final int tangentType = transformer.findType("at_tangent");
		if (tangentType != 0) {
			final String name = vecName(tangentType);
			if (name == null || tangentType == GLSLLexer.VEC2) {
				throw new IllegalStateException("Unsupported at_tangent type token " + tangentType + " for the cube instanced variant");
			}
			transformer.removeVariable("at_tangent");
			transformer.injectVariable("layout(location = " + GlslTransformHelpers.LOC_TANGENT + ") in vec4 iris_CubeTangent;");
			transformer.injectVariable(name + " at_tangent;");
			init.append(" at_tangent = (iris_CubeTangent * (1.0 - 2.0 * iris_cubeMirror))").append(swizzle(tangentType)).append(';');
		}

		assignMidTexCoord(transformer, init, "vec4(0.0, 0.0, 0.0, 1.0)");
	}

	private static void assignMidTexCoord(Transformer transformer, StringBuilder init, String midExpression) {
		final int midType = transformer.findType("mc_midTexCoord");
		if (midType == 0) {
			return;
		}
		final String name = vecName(midType);
		if (name == null) {
			throw new IllegalStateException("Unsupported mc_midTexCoord type token " + midType + " for the instanced variant");
		}
		transformer.removeVariable("mc_midTexCoord");
		transformer.injectVariable(name + " mc_midTexCoord;");
		init.append(" mc_midTexCoord = (").append(midExpression).append(')').append(swizzle(midType)).append(';');
	}

	private static String vecName(int type) {
		return switch (type) {
			case GLSLLexer.VEC2 -> "vec2";
			case GLSLLexer.VEC3 -> "vec3";
			case GLSLLexer.VEC4 -> "vec4";
			default -> null;
		};
	}

	private static String swizzle(int type) {
		return switch (type) {
			case GLSLLexer.VEC2 -> ".xy";
			case GLSLLexer.VEC3 -> ".xyz";
			default -> "";
		};
	}

	private static void foldConstantAttribute(Transformer transformer, String name, String floatVal, String vec2Val, String vec3Val, String vec4Val) {
		final int type = transformer.findType(name);
		if (type == 0) {
			return;
		}
		final String replacement = switch (type) {
			case GLSLLexer.FLOAT -> floatVal;
			case GLSLLexer.VEC2 -> vec2Val;
			case GLSLLexer.VEC3 -> vec3Val;
			case GLSLLexer.VEC4 -> vec4Val;
			default -> throw new IllegalStateException("Unsupported " + name + " type token " + type + " for instanced variant");
		};
		transformer.removeVariable(name);
		transformer.replaceExpression(name, replacement);
	}
}
