package org.soutalab.facet.shader.shaderpack;

import org.soutalab.facet.shader.ShaderLogger;
import org.joml.Vector2f;
import org.joml.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ComputeDirectiveParser {
	public static void setComputeWorkGroups(ComputeSource source, ConstDirectiveParser.ConstDirective directive) {
		List<String> parts = flattenConstructor(directive.getValue(), "ivec3",
				Map.of("ivec2", 2, "ivec3", 3));
		if (parts == null) {
			ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid ivec3 constructor");
			return;
		}

		if (parts.size() == 1) {
			// GLSL splat: ivec3(1) repeats the one scalar in every component.
			String only = parts.get(0);
			parts = List.of(only, only, only);
		}

		if (parts.size() != 3) {
			ShaderLogger.LOGGER.error("Failed to process " + directive +
					": expected 3 arguments to a ivec3 constructor, got " + parts.size());
			return;
		}

		try {
			int groupsX = ConstDirectiveParser.parseGlslInt(parts.get(0));
			int groupsY = ConstDirectiveParser.parseGlslInt(parts.get(1));
			int groupsZ = ConstDirectiveParser.parseGlslInt(parts.get(2));
			// A zero axis is not a legal Vulkan dispatch and a negative
			// one is not a group count at all: the executor used to clamp
			// zero to one group silently, and a negative count threw out
			// of the compiler's Absolute record. Refuse it like a
			// malformed directive, leaving the relative or cover
			// dispatch (or an earlier valid declaration), instead of
			// storing it.
			if (groupsX <= 0 || groupsY <= 0 || groupsZ <= 0) {
				ShaderLogger.LOGGER.error("Failed to process " + directive +
					": workGroups counts must be positive, got " + groupsX + ", " + groupsY + ", " + groupsZ);
				return;
			}
			source.setWorkGroups(new Vector3i(groupsX, groupsY, groupsZ));
		} catch (NumberFormatException e) {
			ShaderLogger.LOGGER.error("Failed to process " + directive, e);
		}
	}

	public static void setComputeWorkGroupsRelative(ComputeSource source, ConstDirectiveParser.ConstDirective directive) {
		List<String> parts = flattenConstructor(directive.getValue(), "vec2",
				Map.of("vec2", 2));
		if (parts == null) {
			ShaderLogger.LOGGER.error("Failed to process " + directive + ": value was not a valid vec2 constructor");
			return;
		}

		if (parts.size() == 1) {
			// GLSL splat: vec2(1) repeats the one scalar in every component.
			String only = parts.get(0);
			parts = List.of(only, only);
		}

		if (parts.size() != 2) {
			ShaderLogger.LOGGER.error("Failed to process " + directive +
					": expected 2 arguments to a vec2 constructor, got " + parts.size());
			return;
		}

		try {
			float scaleX = ConstDirectiveParser.parseGlslFloat(parts.get(0));
			float scaleY = ConstDirectiveParser.parseGlslFloat(parts.get(1));
			// Overflowing literals (1e40) yield Infinity. A non-finite or
			// non-positive fraction of the extent is not a dispatch shape:
			// Infinity would cast to Integer.MAX_VALUE workgroups at
			// dispatch. Refuse it like a malformed directive, leaving the
			// cover default, instead of storing it.
			if (!Float.isFinite(scaleX) || !Float.isFinite(scaleY) || scaleX <= 0.0f || scaleY <= 0.0f) {
				ShaderLogger.LOGGER.error("Failed to process " + directive +
					": workGroupsRender scales must be finite and positive, got " + scaleX + ", " + scaleY);
				return;
			}
			source.setWorkGroupRelative(new Vector2f(scaleX, scaleY));
		} catch (NumberFormatException e) {
			ShaderLogger.LOGGER.error("Failed to process " + directive, e);
		}
	}

	/**
	 * The scalar components of a constructor value, flattening nested
	 * constructors: GLSL builds an ivec3 from smaller vectors
	 * ({@code ivec3(ivec2(8, 4), 2)}, {@code ivec3(8, ivec2(4, 2))},
	 * {@code ivec3(ivec3(8, 4, 2))}, nested splat included), but
	 * splitting on every comma counted a composed constructor as two
	 * parts and refused it, keeping the default dispatch. Each
	 * argument is a scalar or a nested constructor named in
	 * {@code nestedSizes}; anything else - a wrong nested type, an
	 * empty or trailing-comma argument, unbalanced parentheses, a
	 * nested constructor flattening to other than its own component
	 * count - returns null and the caller refuses the directive whole.
	 */
	private static List<String> flattenConstructor(String value, String outerName,
												  Map<String, Integer> nestedSizes) {
		return flattenConstructor(value, 0, value.length(), outerName, nestedSizes, 0);
	}

	private static List<String> flattenConstructor(String value, int from, int to,
												  String outerName,
												  Map<String, Integer> nestedSizes, int depth) {
		if (depth > 4 || !value.regionMatches(from, outerName, 0, outerName.length())) {
			return null;
		}
		// Read every bound in the original value: the argument list was
		// cut out once, split into a substring per argument, and each
		// argument trim-copied again before a nested constructor
		// repeated the same three copies a level down. Parts are
		// located by their bounds here and a scalar is cut out once,
		// when it is kept; the split, trim, padding and nested-count
		// rulings are unchanged.
		int start = from + outerName.length();
		int end = to;
		while (start < end && isAsciiWhitespace(value.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
			end--;
		}
		if (end - start < 2 || value.charAt(start) != '('
				|| value.charAt(end - 1) != ')') {
			return null;
		}

		List<String> components = new ArrayList<>(3);
		int argsEnd = end - 1;
		int partStart = start + 1;
		// Flat argument lists (no nested parenthesis) split by comma
		// jumps; a list carrying parentheses takes the depth scan
		// below, which keeps the unbalanced-parenthesis rulings
		// (a stray ')' drives the depth negative and its commas do
		// not split) exactly as the copied split ruled them.
		int firstOpen = value.indexOf('(', partStart);
		int firstClose = value.indexOf(')', partStart);
		if ((firstOpen < 0 || firstOpen >= argsEnd)
				&& (firstClose < 0 || firstClose >= argsEnd)) {
			while (true) {
				int comma = value.indexOf(',', partStart);
				int partEnd = comma < 0 || comma >= argsEnd ? argsEnd : comma;
				if (!addPart(value, partStart, partEnd, nestedSizes, depth,
						components)) {
					return null;
				}
				if (partEnd >= argsEnd) {
					break;
				}
				partStart = partEnd + 1;
			}
			return components;
		}
		int parenDepth = 0;
		for (int i = start + 1; i <= argsEnd; i++) {
			if (i < argsEnd) {
				char c = value.charAt(i);
				if (c == '(') {
					parenDepth++;
					continue;
				}
				if (c == ')') {
					parenDepth--;
					continue;
				}
				if (c != ',' || parenDepth != 0) {
					continue;
				}
			}
			if (!addPart(value, partStart, i, nestedSizes, depth, components)) {
				return null;
			}
			partStart = i + 1;
		}
		return components;
	}

	/**
	 * One top-level argument, {@code value[partStart, partEnd)},
	 * trimmed by bounds and appended flattened to {@code components}:
	 * false refuses the whole constructor. An empty argument,
	 * including a trailing comma, refuses instead of aliasing the
	 * genuine dispatch.
	 */
	private static boolean addPart(String value, int partStart, int partEnd,
								  Map<String, Integer> nestedSizes, int depth,
								  List<String> components) {
		int trimmedStart = partStart;
		int trimmedEnd = partEnd;
		while (trimmedStart < trimmedEnd
				&& isAsciiWhitespace(value.charAt(trimmedStart))) {
			trimmedStart++;
		}
		while (trimmedEnd > trimmedStart
				&& isAsciiWhitespace(value.charAt(trimmedEnd - 1))) {
			trimmedEnd--;
		}
		if (trimmedStart >= trimmedEnd) {
			return false;
		}
		String nestedName = null;
		for (String candidate : nestedSizes.keySet()) {
			if (trimmedEnd - trimmedStart >= candidate.length()
					&& value.regionMatches(trimmedStart, candidate, 0,
							candidate.length())) {
				nestedName = candidate;
				break;
			}
		}
		if (nestedName == null) {
			int open = value.indexOf('(', trimmedStart);
			int close = value.indexOf(')', trimmedStart);
			if ((open >= 0 && open < trimmedEnd)
					|| (close >= 0 && close < trimmedEnd)
					|| isPadded(value, trimmedStart, trimmedEnd)) {
				return false;
			}
			components.add(value.substring(trimmedStart, trimmedEnd));
			return true;
		}
		List<String> nested = flattenConstructor(value, trimmedStart,
				trimmedEnd, nestedName, nestedSizes, depth + 1);
		if (nested == null) {
			return false;
		}
		if (nested.size() != 1 && nested.size() != nestedSizes.get(nestedName)) {
			// A nested constructor must flatten to its own component
			// count (or a splat): ivec2(8, 4, 2) and ivec3(8, 4) are
			// not constructors GLSL accepts, but their flattened
			// counts landed on the outer total, so
			// ivec3(ivec2(8, 4, 2)) and ivec3(ivec3(8, 4), 2) were
			// stored as a genuine dispatch. Refuse whole, like the
			// other malformed composed forms.
			return false;
		}
		if (nested.size() == 1) {
			// Nested splat: ivec2(8) repeats in every component.
			String only = nested.get(0);
			for (int k = 0; k < nestedSizes.get(nestedName); k++) {
				components.add(only);
			}
		} else {
			components.addAll(nested);
		}
		return true;
	}

	// GLSL whitespace is ASCII. String.trim also strips the
	// FS-GS-RS-US controls (and every control at or below space),
	// and Float.parseFloat trims controls itself, so a
	// control-padded constructor or argument landed as the
	// genuine dispatch even though no pack can mean it.
	private static boolean isAsciiWhitespace(char c) {
		return c == ' ' || c == '\t' || c == '\r' || c == '\n'
				|| c == '\u000b' || c == '\f';
	}

	/** Still edged by a control or Unicode space after the ASCII trim. */
	private static boolean isPadded(String text, int start, int end) {
		char first = text.charAt(start);
		char last = text.charAt(end - 1);
		return first <= ' ' || last <= ' '
				|| Character.isWhitespace(first) || Character.isWhitespace(last);
	}
}
