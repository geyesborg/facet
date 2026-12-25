package org.soutalab.facet.shader.stareval.function;

import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.function.TypedFunction.Parameter;
import org.soutalab.facet.shader.model.UniformType;
import org.soutalab.facet.shader.parsing.MatrixType;
import org.soutalab.facet.shader.parsing.VectorType;

import java.util.List;

public abstract class Type {
	public static final Boolean Boolean = new Boolean();
	public static final Int Int = new Int();
	public static final Float Float = new Float();
	public static final Parameter BooleanParameter = new Parameter(Boolean);
	public static final Parameter IntParameter = new Parameter(Int);
	public static final Parameter FloatParameter = new Parameter(Float);
	/**
	 * Every primitive type in registration order (Boolean, Int, Float),
	 * frozen: {@code VectorType} derives {@code AllVectorTypes} by streaming
	 * this table and {@code IrisFunctions} registers its {@code if} forms by
	 * iterating it, so a holder rewriting an entry of the old public array
	 * would silently change which vector types and function forms get
	 * registered. {@code List.of} keeps the same order and refuses writes.
	 */
	public static final List<Primitive> AllPrimitives =
			List.of(Type.Boolean, Type.Int, Type.Float);

	public static UniformType convert(Type type) {
		if (type == Type.Int) return UniformType.INT;
		else if (type == Type.Boolean) return UniformType.INT;
		else if (type == Type.Float) return UniformType.FLOAT;
		else if (type == VectorType.VEC2) return UniformType.VEC2;
		else if (type == VectorType.VEC3) return UniformType.VEC3;
		else if (type == VectorType.VEC4) return UniformType.VEC4;
		else if (type == VectorType.I_VEC2) return UniformType.VEC2I;
		else if (type == VectorType.I_VEC3) return UniformType.VEC3I;
		else if (type == VectorType.I_VEC4) return UniformType.VEC4I;
		else if (type.equals(VectorType.B_VEC2)) return UniformType.VEC2I;
		else if (type.equals(VectorType.B_VEC3)) return UniformType.VEC3I;
		else if (type.equals(VectorType.B_VEC4)) return UniformType.VEC4I;
		else if (type == MatrixType.MAT3) return UniformType.MAT3;
		else if (type == MatrixType.MAT4) return UniformType.MAT4;
		else throw new IllegalArgumentException("Unsupported custom uniform type: " + type);
	}

	public abstract ConstantExpression createConstant(FunctionReturn functionReturn);

	public abstract Object createArray(int length);

	public abstract void setValueFromReturn(Object array, int index, FunctionReturn value);

	public abstract void getValueFromArray(Object array, int index, FunctionReturn value);

	public abstract String toString();

	public abstract static class Primitive extends Type {
	}

	public static class ObjectType extends Type {
		@Override
		public ConstantExpression createConstant(FunctionReturn functionReturn) {
			Object object = functionReturn.objectReturn;
			return new ConstantExpression(this) {
				@Override
				public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
					functionReturn.objectReturn = object;
				}
			};
		}

		@Override
		public Object createArray(int length) {
			return new Object[length];
		}

		@Override
		public void setValueFromReturn(Object array, int index, FunctionReturn value) {
			Object[] arr = (Object[]) array;
			arr[index] = value.objectReturn;
		}

		@Override
		public void getValueFromArray(Object array, int index, FunctionReturn value) {
			Object[] arr = (Object[]) array;
			value.objectReturn = arr[index];
		}

		@Override
		public String toString() {
			return "Object";
		}
	}

	public static class Boolean extends Primitive {
		@Override
		public ConstantExpression createConstant(FunctionReturn functionReturn) {
			boolean value = functionReturn.booleanReturn;
			return new ConstantExpression(this) {
				@Override
				public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
					functionReturn.booleanReturn = value;
				}
			};
		}

		@Override
		public Object createArray(int length) {
			return new boolean[length];
		}

		@Override
		public void setValueFromReturn(Object array, int index, FunctionReturn value) {
			boolean[] arr = (boolean[]) array;
			arr[index] = value.booleanReturn;
		}

		@Override
		public void getValueFromArray(Object array, int index, FunctionReturn value) {
			boolean[] arr = (boolean[]) array;
			value.booleanReturn = arr[index];
		}

		@Override
		public String toString() {
			return "bool";
		}
	}

	public static class Int extends Primitive {
		@Override
		public ConstantExpression createConstant(FunctionReturn functionReturn) {
			int value = functionReturn.intReturn;
			return new ConstantExpression(this) {
				@Override
				public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
					functionReturn.intReturn = value;
				}
			};
		}

		@Override
		public Object createArray(int length) {
			return new int[length];
		}

		@Override
		public void setValueFromReturn(Object array, int index, FunctionReturn value) {
			int[] arr = (int[]) array;
			arr[index] = value.intReturn;
		}

		@Override
		public void getValueFromArray(Object array, int index, FunctionReturn value) {
			int[] arr = (int[]) array;
			value.intReturn = arr[index];
		}

		@Override
		public String toString() {
			return "int";
		}
	}

	public static class Float extends Primitive {
		@Override
		public ConstantExpression createConstant(FunctionReturn functionReturn) {
			float value = functionReturn.floatReturn;
			return new ConstantExpression(this) {
				@Override
				public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
					functionReturn.floatReturn = value;
				}
			};
		}

		@Override
		public Object createArray(int length) {
			return new float[length];
		}

		@Override
		public void setValueFromReturn(Object array, int index, FunctionReturn value) {
			float[] arr = (float[]) array;
			arr[index] = value.floatReturn;
		}

		@Override
		public void getValueFromArray(Object array, int index, FunctionReturn value) {
			float[] arr = (float[]) array;
			value.floatReturn = arr[index];
		}

		@Override
		public String toString() {
			return "float";
		}
	}
}
