package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

/**
 * A float-vector constructor whose arguments mix scalars and vectors:
 * vec4(vec3, float), vec4(vec2, vec2), vec3(vec4). Components are consumed
 * left to right; a vector argument that overshoots the result size is
 * truncated. Only shapes that first reach the result size at their last
 * argument are registered (see IrisFunctions.addFloatVectorConstructors),
 * so under-filled calls and calls with arguments past the completing one
 * still fail to resolve, matching GLSL.
 *
 * Components are copied out of each evaluated argument immediately: vector
 * results may be a shared JOML instance that the next argument's
 * evaluation would overwrite.
 */
public class MixedVectorConstructor extends AbstractTypedFunction {
	private final int size;

	public MixedVectorConstructor(int size, Type[] parameterTypes) {
		super(VectorType.of(Type.Float, size), parameterTypes);
		this.size = size;
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		float[] components = new float[this.size];
		int cursor = 0;
		for (int i = 0; i < params.length && cursor < this.size; i++) {
			params[i].evaluateTo(context, functionReturn);
			if (this.getParameters()[i].type() == Type.Float) {
				components[cursor++] = functionReturn.floatReturn;
			} else {
				for (float component : IrisFunctions.floatVecComponents(functionReturn.objectReturn)) {
					if (cursor >= this.size) {
						break;
					}
					components[cursor++] = component;
				}
			}
		}
		functionReturn.objectReturn = IrisFunctions.buildFloatVec(components);
	}
}
