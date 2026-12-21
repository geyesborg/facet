package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

import java.util.Arrays;

/**
 * A boolean-vector constructor whose arguments mix scalars and
 * vectors, or a single scalar splat: bvec3(bvec2, bool),
 * bvec4(bvec2, bvec2), bvec2(bvec3), bvec2(true). Components are
 * consumed left to right; a vector argument that overshoots the
 * result size is truncated. Only shapes that first reach the
 * result size at their last argument are registered (see
 * IrisFunctions.addBooleanVectorConstructors), plus the splat
 * shape, so under-filled calls and calls with arguments past the
 * completing one still fail to resolve, matching GLSL. This is
 * the bvec counterpart of {@link MixedVectorConstructor}; only
 * the exact-arity boolean forms were registered, so every splat
 * or mixed bvec call dropped the custom uniform.
 *
 * Components are copied out of each evaluated argument
 * immediately, and every evaluation builds a fresh boolean[].
 */
public class MixedBooleanVectorConstructor extends AbstractTypedFunction {
	private final int size;

	public MixedBooleanVectorConstructor(int size, Type[] parameterTypes) {
		super(switch (size) {
			case 2 -> VectorType.B_VEC2;
			case 3 -> VectorType.B_VEC3;
			case 4 -> VectorType.B_VEC4;
			default -> throw new IllegalArgumentException("bad vector size " + size);
		}, parameterTypes);
		this.size = size;
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		boolean[] components = new boolean[this.size];
		if (params.length == 1 && this.getParameters()[0].type() == Type.Boolean) {
			params[0].evaluateTo(context, functionReturn);
			Arrays.fill(components, functionReturn.booleanReturn);
			functionReturn.objectReturn = components;
			return;
		}
		int cursor = 0;
		for (int i = 0; i < params.length && cursor < this.size; i++) {
			params[i].evaluateTo(context, functionReturn);
			if (this.getParameters()[i].type() == Type.Boolean) {
				components[cursor++] = functionReturn.booleanReturn;
			} else {
				for (boolean component : (boolean[]) functionReturn.objectReturn) {
					if (cursor >= this.size) {
						break;
					}
					components[cursor++] = component;
				}
			}
		}
		functionReturn.objectReturn = components;
	}
}
