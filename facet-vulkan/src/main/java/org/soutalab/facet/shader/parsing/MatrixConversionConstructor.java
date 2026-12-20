package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

import java.util.function.UnaryOperator;

/**
 * A GLSL matN(matM) conversion constructor: the result is an identity
 * matrix whose shared upper-left block is copied from the source matrix.
 * Only the float diagonal forms and mat3(mat4) were registered, so calls
 * like mat4(gbufferModelView) or mat3(myMat2) failed to resolve and the
 * whole custom uniform was dropped. Each (result, source) pair registers
 * as a separate single-argument overload; the conversion is one of the
 * JOML copy constructors, which implement exactly this block copy and
 * identity fill. The source matrix is only read, never mutated, and the
 * result is a fresh instance the caller may retain.
 */
public class MatrixConversionConstructor extends AbstractTypedFunction {
	private final UnaryOperator<Object> conversion;

	public MatrixConversionConstructor(MatrixType<?> resultType, MatrixType<?> sourceType,
									   UnaryOperator<Object> conversion) {
		super(resultType, new Type[]{sourceType});
		this.conversion = conversion;
	}

	@Override
	public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
		params[0].evaluateTo(context, functionReturn);
		functionReturn.objectReturn = this.conversion.apply(functionReturn.objectReturn);
	}
}
