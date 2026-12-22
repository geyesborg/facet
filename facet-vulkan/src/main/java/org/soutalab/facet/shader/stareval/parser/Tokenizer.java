package org.soutalab.facet.shader.stareval.parser;

import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.exception.ParseException;
import org.soutalab.facet.shader.stareval.exception.UnexpectedCharacterException;
import org.soutalab.facet.shader.stareval.exception.UnexpectedEndingException;

class Tokenizer {
	private Tokenizer() {
	}

	static ExpressionElement parse(String input, ParserOptions options) throws ParseException {
		return parseInternal(new StringReader(input), options);
	}

	static ExpressionElement parseInternal(StringReader input, ParserOptions options) throws ParseException {
		// parser stack
		final Parser stack = new Parser();
		ParserOptions.TokenRules tokenRules = options.getTokenRules();

		while (input.canRead()) {
			input.skipWhitespace();

			if (!input.canRead()) {
				break;
			}

			char c = input.read();

			if (tokenRules.isIdStart(c)) {
				final String id = readWhile(input, tokenRules::isIdPart);
				stack.visitId(id);
			} else if (c == '.' && stack.canReadAccess()) {
				input.skipWhitespace();

				if (input.canRead()) {
					char start = input.read();

					if (!tokenRules.isAccessStart(start)) {
						throw new UnexpectedCharacterException("a valid accessor", start, input.getCurrentIndex());
					}

					final String access = readWhile(input, tokenRules::isAccessPart);
					stack.visitAccess(access);
				} else {
					throw new UnexpectedEndingException("An expression can't end with '.'");
				}
			} else if (tokenRules.isNumberStart(c)) {
				// start parsing a number
				final String numberString = readNumber(input, tokenRules);
				stack.visitNumber(numberString);
			} else if (c == '(') {
				stack.visitOpeningParenthesis();
			} else if (c == ',') {
				stack.visitComma(input.getCurrentIndex());
			} else if (c == ')') {
				stack.visitClosingParenthesis(input.getCurrentIndex());
			} else {
				if (stack.canReadBinaryOp()) {
					// maybe binary operator
					OpResolver<? extends BinaryOp> resolver = options.getBinaryOpResolver(c);

					if (resolver != null) {
						stack.visitBinaryOperator(resolver.resolve(input));
						continue;
					}
				} else {
					// maybe unary operator
					OpResolver<? extends UnaryOp> resolver = options.getUnaryOpResolver(c);

					if (resolver != null) {
						stack.visitUnaryOperator(resolver.resolve(input));
						continue;
					}
				}

				throw new UnexpectedCharacterException(c, input.getCurrentIndex());
			}
		}

		return stack.getFinal(input.getCurrentIndex());
	}

	/**
	 * Reads one number token. A sign directly after the exponent marker
	 * of a decimal literal belongs to the literal ({@code 1e+2},
	 * {@code 1e-2}); without it those spellings tokenised as the number
	 * {@code 1e} plus an operator and the custom uniform using them
	 * dropped as an illegal number. A radix literal keeps its operator
	 * ({@code 0x1e+2} is {@code 0x1e + 2}), and a dangling exponent
	 * ({@code 1e+}) is taken whole so the resolver refuses it instead
	 * of reading a value out of it.
	 */
	private static String readNumber(StringReader input, ParserOptions.TokenRules tokenRules) {
		input.mark();

		while (input.canRead() && tokenRules.isNumberPart(input.peek())) {
			input.skipOneCharacter();
		}

		String soFar = input.substring();
		char last = soFar.charAt(soFar.length() - 1);
		boolean radix = soFar.length() >= 2 && soFar.charAt(0) == '0'
				&& (soFar.charAt(1) == 'x' || soFar.charAt(1) == 'X'
						|| soFar.charAt(1) == 'b' || soFar.charAt(1) == 'B');

		if (!radix && (last == 'e' || last == 'E') && input.canRead()
				&& (input.peek() == '+' || input.peek() == '-')) {
			input.skipOneCharacter();

			while (input.canRead() && tokenRules.isNumberPart(input.peek())) {
				input.skipOneCharacter();
			}
		}

		return input.substring();
	}

	/**
	 * The returned value includes the last value btw;
	 */
	private static String readWhile(StringReader input, CharPredicate predicate) {
		input.mark();

		while (input.canRead()) {
			if (!predicate.test(input.peek())) {
				break;
			}

			// NB: Do not skip whitespace here implicitly.
			input.skipOneCharacter();
		}

		return input.substring();
	}

	private interface CharPredicate {
		boolean test(char c);
	}
}


