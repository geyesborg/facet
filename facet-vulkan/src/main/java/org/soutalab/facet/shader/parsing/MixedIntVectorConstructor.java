package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

/**
 * An int-vector constructor whose arguments mix scalars and vectors:
 * ivec4(ivec3, int), ivec4(ivec2, ivec2), ivec3(ivec4). Components are
 * consumed left to right; a vector argument that overshoots the result
 * size is truncated. Only shapes that first reach the result size at
 * their last argument are registered (see
 * IrisFunctions.addIntVectorConstructors), so under-filled calls and
 * calls with arguments past the completing one still fail to resolve,
 * matching GLSL. This is the ivec counterpart of
 * {@link MixedVectorConstructor}; only the float vec forms were
 * registered, so every mixed ivec call dropped the custom uniform.
 *
 * Components are copied out of each evaluated argument immediately:
 * vector results may be a shared JOML instance that the next
 * argument's evaluation would overwrite.
 */
public class MixedIntVectorConstructor extends AbstractTypedFunction {
	private final int size;

	public MixedIntVectorConstructor(int size, Type[] parameterTypes) {
		super(switch (size) {
			case 2 -> VectorType.I_VEC2;
			case 3 -> VectorType.I_VEC3;
			case 4 -> VectorType.I_VEC4;
			default -> throw new IllegalArgumentException("bad vector size " + size);
		}, parameterTypes);
		this.size = size;
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		int[] components = new int[this.size];
		int cursor = 0;
		for (int i = 0; i < params.length && cursor < this.size; i++) {
			params[i].evaluateTo(context, functionReturn);
			if (this.getParameters()[i].type() == Type.Int) {
				components[cursor++] = functionReturn.intReturn;
			} else {
				for (int component : IrisFunctions.intVecComponents(functionReturn.objectReturn)) {
					if (cursor >= this.size) {
						break;
					}
					components[cursor++] = component;
				}
			}
		}
		functionReturn.objectReturn = IrisFunctions.buildIntVec(components);
	}
}
