package org.soutalab.facet.shader.parsing;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

/**
 * A GLSL matrix constructor from scalars or from column vectors:
 * mat2(1.0, 2.0, 3.0, 4.0), mat3(col0, col1, col2), mat4 with
 * sixteen scalars. Only the diagonal matN(float) and matN(matM)
 * conversion forms were registered, so these calls failed to
 * resolve and the whole custom uniform was dropped. Components
 * are consumed in GLSL column-major order: the first arguments
 * fill the first column. Only the full scalar form and the
 * column-vector form are registered; mixed scalar/vector shapes
 * stay unregistered and fail closed. Components are copied out
 * of each evaluated argument immediately, and every evaluation
 * builds a fresh matrix the caller may retain.
 */
public class MatrixColumnConstructor extends AbstractTypedFunction {
	private final int size;

	public MatrixColumnConstructor(MatrixType<?> resultType, int size, Type[] parameterTypes) {
		super(resultType, parameterTypes);
		this.size = size;
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		float[] components = new float[this.size * this.size];
		int cursor = 0;
		for (int i = 0; i < params.length; i++) {
			params[i].evaluateTo(context, functionReturn);
			if (this.getParameters()[i].type() == Type.Float) {
				components[cursor++] = functionReturn.floatReturn;
			} else {
				for (float component : IrisFunctions.floatVecComponents(functionReturn.objectReturn)) {
					components[cursor++] = component;
				}
			}
		}
		functionReturn.objectReturn = switch (this.size) {
			case 2 -> new Matrix2f()
					.m00(components[0]).m01(components[1])
					.m10(components[2]).m11(components[3]);
			case 3 -> new Matrix3f()
					.m00(components[0]).m01(components[1]).m02(components[2])
					.m10(components[3]).m11(components[4]).m12(components[5])
					.m20(components[6]).m21(components[7]).m22(components[8]);
			default -> new Matrix4f()
					.m00(components[0]).m01(components[1]).m02(components[2]).m03(components[3])
					.m10(components[4]).m11(components[5]).m12(components[6]).m13(components[7])
					.m20(components[8]).m21(components[9]).m22(components[10]).m23(components[11])
					.m30(components[12]).m31(components[13]).m32(components[14]).m33(components[15]);
		};
	}
}
