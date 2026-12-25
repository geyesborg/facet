package org.soutalab.facet.shader.stareval.parser;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.soutalab.facet.shader.stareval.exception.ParseException;
import org.soutalab.facet.shader.stareval.exception.UnexpectedCharacterException;
import org.soutalab.facet.shader.stareval.exception.UnexpectedEndingException;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * OpResolver maps the trailing characters identifying an operator to an actual operator.
 *
 * @param <T>
 */
abstract class OpResolver<T> {
	abstract T resolve(StringReader input) throws ParseException;

	static class Builder<T> {
		private final Map<String, T> map;

		public Builder() {
			map = new Object2ObjectOpenHashMap<>();
		}

		public void singleChar(T op) {
			multiChar("", op);
		}

		/**
		 * Adds a new multi-character operator. Calling this with an empty string is equivalent to calling singleChar.
		 *
		 * @param trailing every character after the first character of the operator.
		 */
		public void multiChar(String trailing, T op) {
			// Refuse before the table changes: putting first and
			// checking the displaced value afterwards meant a
			// duplicate threw only after it had already replaced
			// the original operator, and a null first registration
			// made the duplicate check pass silently. A null
			// trailing/op likewise landed in the table and only
			// surfaced inside build()/resolve().
			Objects.requireNonNull(trailing);
			Objects.requireNonNull(op);
			if (map.containsKey(trailing)) {
				throw new RuntimeException("Tried to add multiple operators that map to the same string.");
			}
			map.put(trailing, op);
		}

		public OpResolver<T> build() {
			if (map.isEmpty()) {
				throw new RuntimeException("Tried to build an operator resolver tree that contains no operators.");
			}

			T singleChar = map.get("");
			Map<Character, T> dualChar = new HashMap<>();
			for (Map.Entry<String, T> subEntry : map.entrySet()) {
				if ("".equals(subEntry.getKey())) {
					continue;
				}
				if (subEntry.getKey().length() != 1) {
					throw new RuntimeException("unimplemented: Optimized operator resolver trees can " +
						"currently only be built of operators that contain one or two characters.");
				}
				dualChar.put(subEntry.getKey().charAt(0), subEntry.getValue());
			}

			if (dualChar.isEmpty()) {
				return new OpResolver.SingleChar<>(singleChar);
			}
			if (singleChar == null && dualChar.size() == 1) {
				Map.Entry<Character, T> only = dualChar.entrySet().iterator().next();
				return new OpResolver.DualChar<>(only.getValue(), only.getKey());
			}
			if (singleChar != null && dualChar.size() == 1) {
				Map.Entry<Character, T> only = dualChar.entrySet().iterator().next();
				return new OpResolver.SingleDualChar<>(singleChar, only.getValue(), only.getKey());
			}
			// More than two operators share a first character, as with
			// <, <= and << once the GLSL shift operators exist.
			return new OpResolver.MultiChar<>(singleChar, dualChar);
		}
	}

	/**
	 * Matches a single-character operator.
	 */
	static class SingleChar<T> extends OpResolver<T> {
		private final T op;

		SingleChar(T op) {
			this.op = op;
		}

		@Override
		T resolve(StringReader input) {
			return this.op;
		}
	}

	/**
	 * Matches a two-character operator.
	 */
	static class DualChar<T> extends OpResolver<T> {
		private final T op;
		private final char secondChar;

		DualChar(T op, char secondChar) {
			this.op = op;
			this.secondChar = secondChar;
		}

		@Override
		T resolve(StringReader input) throws ParseException {
			// A dual-only operator (==, !=) cut off by the end of the
			// expression (1 =, a !) has no second character to read:
			// read() peeked past the end and escaped as
			// StringIndexOutOfBoundsException instead of the
			// ParseException every other incomplete form refuses
			// with (MultiChar below already refuses this way).
			if (!input.canRead()) {
				throw new UnexpectedEndingException(
						"An expression can't end with an incomplete operator");
			}
			input.read(this.secondChar);
			return this.op;
		}
	}

	/**
	 * Matches either a dual character operator or a single character operator.
	 */
	static class SingleDualChar<T> extends OpResolver<T> {
		private final T singleCharOperator;
		private final T doubleCharOperator;
		private final char secondChar;

		SingleDualChar(T singleCharOperator, T doubleCharOperator, char secondChar) {
			this.singleCharOperator = singleCharOperator;
			this.doubleCharOperator = doubleCharOperator;
			this.secondChar = secondChar;
		}

		@Override
		T resolve(StringReader input) {
			if (input.tryRead(this.secondChar)) {
				return this.doubleCharOperator;
			} else {
				return this.singleCharOperator;
			}
		}
	}

	/**
	 * Matches any of several two-character operators sharing a first
	 * character, falling back to the single-character operator when one
	 * is registered and the next character starts no two-character form.
	 */
	static class MultiChar<T> extends OpResolver<T> {
		private final T singleCharOperator;
		private final Map<Character, T> doubleCharOperators;

		MultiChar(T singleCharOperator, Map<Character, T> doubleCharOperators) {
			this.singleCharOperator = singleCharOperator;
			this.doubleCharOperators = doubleCharOperators;
		}

		@Override
		T resolve(StringReader input) throws ParseException {
			if (input.canRead()) {
				T doubleCharOperator = this.doubleCharOperators.get(input.peek());
				if (doubleCharOperator != null) {
					input.skipOneCharacter();
					return doubleCharOperator;
				}
			}
			if (this.singleCharOperator != null) {
				return this.singleCharOperator;
			}
			if (!input.canRead()) {
				throw new UnexpectedEndingException("An expression can't end with an incomplete operator");
			}
			throw new UnexpectedCharacterException(input.peek(), input.getCurrentIndex());
		}
	}
}
