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
	// GLSL precedence, tightest first: multiplicative, additive,
	// shift, relational, equality, bitwise &, ^, |, logical &&, ^^, ||.
	// Relational binds tighter than equality (true == 1 < 2 is
	// true == (1 < 2)); shift binds looser than additive
	// (1 << 2 + 1 is 1 << 3); equality binds tighter than &
	// (1 & 3 == 1 is 1 & (3 == 1), a type error, as in GLSL).
	static final BinaryOp ShiftLeft = new BinaryOp("shiftLeft", 2);
	static final BinaryOp ShiftRight = new BinaryOp("shiftRight", 2);
	static final BinaryOp LessThan = new BinaryOp("lessThan", 3);
	static final BinaryOp MoreThan = new BinaryOp("moreThan", 3);
	static final BinaryOp LessThanOrEquals = new BinaryOp("lessThanOrEquals", 3);
	static final BinaryOp MoreThanOrEquals = new BinaryOp("moreThanOrEquals", 3);
	static final BinaryOp Equals = new BinaryOp("equals", 4);
	static final BinaryOp NotEquals = new BinaryOp("notEquals", 4);
	static final BinaryOp BitwiseAnd = new BinaryOp("bitwiseAnd", 5);
	static final BinaryOp BitwiseXor = new BinaryOp("bitwiseXor", 6);
	static final BinaryOp BitwiseOr = new BinaryOp("bitwiseOr", 7);
	static final BinaryOp And = new BinaryOp("and", 8);
	static final BinaryOp Xor = new BinaryOp("xor", 9);
	static final BinaryOp Or = new BinaryOp("or", 10);
	static final UnaryOp Not = new UnaryOp("not");
	static final UnaryOp Negate = new UnaryOp("negate");
	static final UnaryOp BitwiseNot = new UnaryOp("bitwiseNot");
	static final UnaryOp Plus = new UnaryOp("plus");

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

		builder.addBinaryOp("<<", ShiftLeft);
		builder.addBinaryOp(">>", ShiftRight);

		builder.addBinaryOp("&", BitwiseAnd);
		builder.addBinaryOp("^", BitwiseXor);
		builder.addBinaryOp("|", BitwiseOr);

		builder.addBinaryOp("&&", And);
		builder.addBinaryOp("^^", Xor);
		builder.addBinaryOp("||", Or);

		builder.addUnaryOp("!", Not);
		builder.addUnaryOp("-", Negate);
		builder.addUnaryOp("~", BitwiseNot);
		builder.addUnaryOp("+", Plus);

		options = builder.build();
	}
}
