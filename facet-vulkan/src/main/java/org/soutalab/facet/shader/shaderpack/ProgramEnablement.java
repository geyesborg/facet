package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.Optional;

/**
 * Evaluates a {@code program.<dimension>/<name>.enabled} value against the pack's
 * option values. The value grammar is the one the yardstick packs write: a bare
 * boolean option name ({@code MOTION_BLUR}), the literals {@code true} / {@code
 * false}, negation and boolean composition ({@code FXAA && !RETRO_FILTER}), and
 * numeric comparisons over string options ({@code COLORED_LIGHTING == 0},
 * {@code SHADOW_QUALITY == -1}). An identifier the option set does not define
 * evaluates to false: a gate can only be opened by an option the pack itself
 * declares, so an unresolved gate keeps its program off instead of running it
 * unconditionally.
 */
public final class ProgramEnablement {

	private ProgramEnablement() {
	}

	public static boolean evaluate(String expression, OptionValues values) {
		if (expression == null) {
			return true;
		}
		String trimmed = expression.trim();
		if (trimmed.isEmpty() || "true".equals(trimmed)) {
			return true;
		}
		if ("false".equals(trimmed)) {
			return false;
		}
		Parser parser = new Parser(trimmed, values);
		boolean result = parser.parseOr();
		return result && parser.atEnd();
	}

	private static final class Parser {
		private final String input;
		private final OptionValues values;
		private int pos;

		Parser(String input, OptionValues values) {
			this.input = input;
			this.values = values;
		}

		boolean atEnd() {
			skipWhitespace();
			return pos >= input.length();
		}

		boolean parseOr() {
			boolean result = parseAnd();
			while (true) {
				skipWhitespace();
				if (input.startsWith("||", pos)) {
					pos += 2;
					result = parseAnd() || result;
				} else {
					return result;
				}
			}
		}

		boolean parseAnd() {
			boolean result = parseUnary();
			while (true) {
				skipWhitespace();
				if (input.startsWith("&&", pos)) {
					pos += 2;
					result = parseUnary() && result;
				} else {
					return result;
				}
			}
		}

		boolean parseUnary() {
			skipWhitespace();
			if (pos < input.length() && input.charAt(pos) == '!'
					&& !input.startsWith("!=", pos)) {
				pos++;
				return !parseUnary();
			}
			return parseComparison();
		}

		boolean parseComparison() {
			skipWhitespace();
			if (pos < input.length() && input.charAt(pos) == '(') {
				pos++;
				boolean inner = parseOr();
				skipWhitespace();
				if (pos < input.length() && input.charAt(pos) == ')') {
					pos++;
				}
				return inner;
			}
			String identifier = parseIdentifier();
			if (identifier == null) {
				// A bare numeric literal: nonzero is true.
				Double literal = parseNumber();
				return literal != null && literal != 0.0;
			}
			skipWhitespace();
			String operator = parseOperator();
			if (operator == null) {
				return booleanValue(identifier);
			}
			Double rhs = parseNumber();
			if (rhs == null) {
				return false;
			}
			Double lhs = numericValue(identifier);
			if (lhs == null) {
				// An undefined option has no numeric value: only != holds.
				return "!=".equals(operator);
			}
			return switch (operator) {
				case "==" -> lhs.doubleValue() == rhs.doubleValue();
				case "!=" -> lhs.doubleValue() != rhs.doubleValue();
				case "<" -> lhs < rhs;
				case "<=" -> lhs <= rhs;
				case ">" -> lhs > rhs;
				case ">=" -> lhs >= rhs;
				default -> false;
			};
		}

		private boolean booleanValue(String name) {
			if ("true".equals(name)) {
				return true;
			}
			if ("false".equals(name)) {
				return false;
			}
			OptionalBoolean bool = values.getBooleanValue(name);
			if (bool == OptionalBoolean.TRUE) {
				return true;
			}
			if (bool == OptionalBoolean.FALSE) {
				return false;
			}
			if (values.getOptionSet().getBooleanOptions().containsKey(name)) {
				return values.getBooleanValueOrDefault(name);
			}
			Double numeric = numericValue(name);
			return numeric != null && numeric != 0.0;
		}

		private Double numericValue(String name) {
			Optional<String> string = values.getStringValue(name);
			if (string.isPresent()) {
				try {
					return Double.parseDouble(string.get().trim());
				} catch (NumberFormatException ignored) {
					return null;
				}
			}
			OptionalBoolean bool = values.getBooleanValue(name);
			if (bool == OptionalBoolean.TRUE) {
				return 1.0;
			}
			if (bool == OptionalBoolean.FALSE) {
				return 0.0;
			}
			return null;
		}

		private String parseIdentifier() {
			skipWhitespace();
			int start = pos;
			while (pos < input.length()) {
				char c = input.charAt(pos);
				if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '-') {
					pos++;
				} else {
					break;
				}
			}
			if (pos == start) {
				return null;
			}
			String identifier = input.substring(start, pos);
			// A leading digit means this was a number, not an identifier.
			if (Character.isDigit(identifier.charAt(0))) {
				pos = start;
				return null;
			}
			return identifier;
		}

		private String parseOperator() {
			for (String operator : new String[]{"==", "!=", "<=", ">=", "<", ">"}) {
				if (input.startsWith(operator, pos)) {
					pos += operator.length();
					return operator;
				}
			}
			return null;
		}

		private Double parseNumber() {
			skipWhitespace();
			int start = pos;
			if (pos < input.length() && (input.charAt(pos) == '-' || input.charAt(pos) == '+')) {
				pos++;
			}
			boolean digits = false;
			while (pos < input.length()
					&& (Character.isDigit(input.charAt(pos)) || input.charAt(pos) == '.')) {
				digits = digits || Character.isDigit(input.charAt(pos));
				pos++;
			}
			if (!digits) {
				pos = start;
				return null;
			}
			try {
				return Double.parseDouble(input.substring(start, pos));
			} catch (NumberFormatException e) {
				pos = start;
				return null;
			}
		}

		private void skipWhitespace() {
			while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
				pos++;
			}
		}
	}
}
