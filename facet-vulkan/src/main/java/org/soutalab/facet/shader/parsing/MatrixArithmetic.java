package org.soutalab.facet.shader.parsing;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

/**
 * GLSL matrix arithmetic operators for custom uniform expressions:
 * matN + matN and matN - matN component-wise, matN * matN, matN * vecN
 * and vecN * matN linear-algebraic in operand order, matN * float,
 * float * matN and matN / float scaling every component, and unary
 * -matN and matN == matN / matN != matN, for N = 2, 3, 4. Only the
 * matrix constructors/conversions were
 * registered, so a custom uniform written gbufferModelView * vec4(...)
 * or mat4(...) * 2.0 failed to resolve and was dropped. Sources are only
 * read, never mutated (they may be shared uniforms), and every result is
 * a fresh instance the caller may retain. Mismatched sizes and the
 * non-GLSL float / matN and matN + float forms stay unregistered and
 * fail closed.
 */
final class MatrixArithmetic {
	private MatrixArithmetic() {
	}

	static void register() {
		registerSize(MatrixType.MAT2, VectorType.VEC2, 2);
		registerSize(MatrixType.MAT3, VectorType.VEC3, 3);
		registerSize(MatrixType.MAT4, VectorType.VEC4, 4);
	}

	private static void registerSize(MatrixType<?> matrix, VectorType vector, int size) {
		IrisFunctions.add("add", binary(matrix, matrix, matrix,
				(a, b) -> componentWise(a, b, size, (x, y) -> x + y)));
		IrisFunctions.add("subtract", binary(matrix, matrix, matrix,
				(a, b) -> componentWise(a, b, size, (x, y) -> x - y)));
		IrisFunctions.add("multiply", binary(matrix, matrix, matrix,
				(a, b) -> multiplyMatrices(a, b, size)));
		IrisFunctions.add("multiply", binary(vector, matrix, vector,
				(a, b) -> multiplyMatrixVector(a, b, size)));
		IrisFunctions.add("multiply", binary(vector, vector, matrix,
				(a, b) -> multiplyVectorMatrix(a, b, size)));
		IrisFunctions.add("multiply", matrixScalar(matrix, size, false));
		IrisFunctions.add("multiply", scalarMatrix(matrix, size));
		IrisFunctions.add("divide", matrixScalar(matrix, size, true));
		// GLSL matrix equality: == is true only when every
		// component matches, != is its negation. Only the
		// arithmetic operators were registered, so a bool custom
		// uniform written gbufferModelView == mat4(1.0) dropped
		// while vec/ivec/bvec equality resolves.
		IrisFunctions.add("equals", equality(matrix, size, false));
		IrisFunctions.add("notEquals", equality(matrix, size, true));
		IrisFunctions.add("negate", new AbstractTypedFunction(matrix, new Type[]{matrix}) {
			@Override
			public void evaluateTo(Expression[] params, FunctionContext context,
								   FunctionReturn functionReturn) {
				params[0].evaluateTo(context, functionReturn);
				float[][] m = components(functionReturn.objectReturn, size);
				for (int col = 0; col < size; col++) {
					for (int row = 0; row < size; row++) {
						m[col][row] = -m[col][row];
					}
				}
				functionReturn.objectReturn = matrix(m, size);
			}
		});
	}

	private interface BinaryOp {
		Object apply(Object a, Object b);
	}

	private interface ComponentOp {
		float apply(float a, float b);
	}

	private static AbstractTypedFunction binary(Type result, Type left, Type right, BinaryOp op) {
		return new AbstractTypedFunction(result, new Type[]{left, right}) {
			@Override
			public void evaluateTo(Expression[] params, FunctionContext context,
								   FunctionReturn functionReturn) {
				params[0].evaluateTo(context, functionReturn);
				Object a = functionReturn.objectReturn;
				params[1].evaluateTo(context, functionReturn);
				functionReturn.objectReturn = op.apply(a, functionReturn.objectReturn);
			}
		};
	}

	private static AbstractTypedFunction equality(MatrixType<?> matrix, int size, boolean inverted) {
		return new AbstractTypedFunction(Type.Boolean, new Type[]{matrix, matrix}) {
			@Override
			public void evaluateTo(Expression[] params, FunctionContext context,
								   FunctionReturn functionReturn) {
				params[0].evaluateTo(context, functionReturn);
				// Copy the components out before evaluating the second
				// operand: both may be the same shared instance.
				float[][] a = components(functionReturn.objectReturn, size);
				params[1].evaluateTo(context, functionReturn);
				float[][] b = components(functionReturn.objectReturn, size);
				boolean equal = true;
				for (int col = 0; col < size && equal; col++) {
					for (int row = 0; row < size; row++) {
						if (a[col][row] != b[col][row]) {
							equal = false;
							break;
						}
					}
				}
				functionReturn.booleanReturn = equal != inverted;
			}
		};
	}

	private static AbstractTypedFunction matrixScalar(MatrixType<?> matrix, int size, boolean divide) {
		return new AbstractTypedFunction(matrix, new Type[]{matrix, Type.Float}) {
			@Override
			public void evaluateTo(Expression[] params, FunctionContext context,
								   FunctionReturn functionReturn) {
				params[0].evaluateTo(context, functionReturn);
				Object m = functionReturn.objectReturn;
				params[1].evaluateTo(context, functionReturn);
				float scalar = functionReturn.floatReturn;
				functionReturn.objectReturn = scale(m, size, divide ? 1.0f / scalar : scalar);
			}
		};
	}

	private static AbstractTypedFunction scalarMatrix(MatrixType<?> matrix, int size) {
		return new AbstractTypedFunction(matrix, new Type[]{Type.Float, matrix}) {
			@Override
			public void evaluateTo(Expression[] params, FunctionContext context,
								   FunctionReturn functionReturn) {
				params[0].evaluateTo(context, functionReturn);
				float scalar = functionReturn.floatReturn;
				params[1].evaluateTo(context, functionReturn);
				functionReturn.objectReturn = scale(functionReturn.objectReturn, size, scalar);
			}
		};
	}

	/** Components as [column][row], matching JOML get/set and GLSL m[col][row]. */
	private static float[][] components(Object matrix, int size) {
		float[][] m = new float[size][size];
		for (int col = 0; col < size; col++) {
			for (int row = 0; row < size; row++) {
				m[col][row] = switch (size) {
					case 2 -> ((Matrix2f) matrix).get(col, row);
					case 3 -> ((Matrix3f) matrix).get(col, row);
					default -> ((Matrix4f) matrix).get(col, row);
				};
			}
		}
		return m;
	}

	private static Object matrix(float[][] m, int size) {
		return switch (size) {
			case 2 -> {
				Matrix2f result = new Matrix2f();
				for (int col = 0; col < size; col++) {
					for (int row = 0; row < size; row++) {
						result.set(col, row, m[col][row]);
					}
				}
				yield result;
			}
			case 3 -> {
				Matrix3f result = new Matrix3f();
				for (int col = 0; col < size; col++) {
					for (int row = 0; row < size; row++) {
						result.set(col, row, m[col][row]);
					}
				}
				yield result;
			}
			default -> {
				Matrix4f result = new Matrix4f();
				for (int col = 0; col < size; col++) {
					for (int row = 0; row < size; row++) {
						result.set(col, row, m[col][row]);
					}
				}
				yield result;
			}
		};
	}

	private static float[] vectorComponents(Object vector, int size) {
		return switch (size) {
			case 2 -> new float[]{((Vector2f) vector).x, ((Vector2f) vector).y};
			case 3 -> new float[]{((Vector3f) vector).x, ((Vector3f) vector).y, ((Vector3f) vector).z};
			default -> new float[]{((Vector4f) vector).x, ((Vector4f) vector).y,
					((Vector4f) vector).z, ((Vector4f) vector).w};
		};
	}

	private static Object vector(float[] v, int size) {
		return switch (size) {
			case 2 -> new Vector2f(v[0], v[1]);
			case 3 -> new Vector3f(v[0], v[1], v[2]);
			default -> new Vector4f(v[0], v[1], v[2], v[3]);
		};
	}

	private static Object componentWise(Object a, Object b, int size, ComponentOp op) {
		float[][] left = components(a, size);
		float[][] right = components(b, size);
		for (int col = 0; col < size; col++) {
			for (int row = 0; row < size; row++) {
				left[col][row] = op.apply(left[col][row], right[col][row]);
			}
		}
		return matrix(left, size);
	}

	private static Object scale(Object a, int size, float scalar) {
		float[][] m = components(a, size);
		for (int col = 0; col < size; col++) {
			for (int row = 0; row < size; row++) {
				m[col][row] *= scalar;
			}
		}
		return matrix(m, size);
	}

	private static Object multiplyMatrices(Object a, Object b, int size) {
		float[][] left = components(a, size);
		float[][] right = components(b, size);
		float[][] result = new float[size][size];
		for (int col = 0; col < size; col++) {
			for (int row = 0; row < size; row++) {
				float sum = 0.0f;
				for (int k = 0; k < size; k++) {
					sum += left[k][row] * right[col][k];
				}
				result[col][row] = sum;
			}
		}
		return matrix(result, size);
	}

	private static Object multiplyMatrixVector(Object a, Object b, int size) {
		float[][] m = components(a, size);
		float[] v = vectorComponents(b, size);
		float[] result = new float[size];
		for (int row = 0; row < size; row++) {
			float sum = 0.0f;
			for (int col = 0; col < size; col++) {
				sum += m[col][row] * v[col];
			}
			result[row] = sum;
		}
		return vector(result, size);
	}

	private static Object multiplyVectorMatrix(Object a, Object b, int size) {
		float[] v = vectorComponents(a, size);
		float[][] m = components(b, size);
		float[] result = new float[size];
		for (int col = 0; col < size; col++) {
			float sum = 0.0f;
			for (int row = 0; row < size; row++) {
				sum += v[row] * m[col][row];
			}
			result[col] = sum;
		}
		return vector(result, size);
	}
}
