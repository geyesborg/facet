package org.soutalab.facet.shader.parsing;

import org.soutalab.facet.shader.stareval.parser.BinaryOp;
import org.soutalab.facet.shader.stareval.parser.ParserOptions;
import org.soutalab.facet.shader.stareval.parser.UnaryOp;

public class IrisOptions {
	public static final ParserOptions options;
	static final BinaryOp Multiply = new BinaryOp("multiply", 0);
	static final BinaryOp Divide = new BinaryOp("divide", 0);
	static final BinaryOp Remainder = new BinaryOp("remainder", 0);
	static final BinaryOp Add = new BinaryOp("add", 1);
	static final BinaryOp Subtract = new BinaryOp("subtract", 1);
	// Relational operators bind tighter than equality, as in GLSL/C:
	// true == 1 < 2 is true == (1 < 2), not (true == 1) < 2.
	static final BinaryOp LessThan = new BinaryOp("lessThan", 2);
	static final BinaryOp MoreThan = new BinaryOp("moreThan", 2);
	static final BinaryOp LessThanOrEquals = new BinaryOp("lessThanOrEquals", 2);
	static final BinaryOp MoreThanOrEquals = new BinaryOp("moreThanOrEquals", 2);
	static final BinaryOp Equals = new BinaryOp("equals", 3);
	static final BinaryOp NotEquals = new BinaryOp("notEquals", 3);
	// Logical operators in GLSL order: && binds tighter than ^^,
	// which binds tighter than ||.
	static final BinaryOp And = new BinaryOp("and", 4);
	static final BinaryOp Xor = new BinaryOp("xor", 5);
	static final BinaryOp Or = new BinaryOp("or", 6);
	static final UnaryOp Not = new UnaryOp("not");
	static final UnaryOp Negate = new UnaryOp("negate");

	static {
		final ParserOptions.Builder builder = new ParserOptions.Builder();
		builder.addBinaryOp("*", Multiply);
		builder.addBinaryOp("/", Divide);
		builder.addBinaryOp("%", Remainder);

		builder.addBinaryOp("+", Add);
		builder.addBinaryOp("-", Subtract);

		builder.addBinaryOp("==", Equals);
		builder.addBinaryOp("!=", NotEquals);
		builder.addBinaryOp("<", LessThan);
		builder.addBinaryOp(">", MoreThan);
		builder.addBinaryOp("<=", LessThanOrEquals);
		builder.addBinaryOp(">=", MoreThanOrEquals);

		builder.addBinaryOp("≠", NotEquals);
		builder.addBinaryOp("≤", LessThanOrEquals);
		builder.addBinaryOp("≥", MoreThanOrEquals);

		builder.addBinaryOp("&&", And);
		builder.addBinaryOp("^^", Xor);
		builder.addBinaryOp("||", Or);

		builder.addUnaryOp("!", Not);
		builder.addUnaryOp("-", Negate);

		options = builder.build();
	}
}
