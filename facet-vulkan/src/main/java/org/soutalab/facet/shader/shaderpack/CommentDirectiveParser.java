package org.soutalab.facet.shader.shaderpack;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Parses comment-based directives found in shader source files of the form:
 *
 * <pre>/* KEY:VALUE *<i></i>/</pre>
 * <p>
 * A common example is draw buffer directives:
 *
 * <pre>/* DRAWBUFFERS:157 *<i></i>/</pre>
 * <p>
 * A given directive should only occur once in a shader file. If there are multiple occurrences of a directive with a
 * given key, the last occurrence is used.
 */
public class CommentDirectiveParser {
	// Directives take the following form:
	// /* KEY:VALUE */

	private CommentDirectiveParser() {
		// cannot be constructed
	}

	public static Optional<CommentDirective> findDirective(String haystack, CommentDirective.Type type) {
		String needle = type.name();

		return scanComment(haystack, needle).map(scan ->
			new CommentDirective(CommentDirective.Type.valueOf(needle), scan.value, scan.location));
	}

	/**
	 * The value of the comment directive with the given key
	 * ({@code /* KEY:value *}{@code /}) in the haystack, or empty when the
	 * haystack carries none. The pack-level comment directives
	 * ({@code SHADOWRES}, {@code SHADOWFOV}, {@code GAUX4FORMAT}, ...) have no
	 * {@link CommentDirective.Type} of their own; they are looked up by key
	 * through the same scan the typed directives use.
	 */
	public static Optional<String> findCommentValue(String haystack, String key) {
		return scanComment(haystack, key).map(scan -> scan.value);
	}

	/** One located comment directive: its trimmed value and where its key starts. */
	private record CommentScan(String value, int location) {
	}

	private static Optional<CommentScan> scanComment(String haystack, String needle) {
		String prefix = needle + ":";
		String suffix = "*/";

		// Search backward from the end so the last valid /* KEY:VALUE */ takes precedence,
		// skipping any non-directive occurrences (e.g. prose or line comments) that follow it.
		int searchFrom = haystack.length();
		while (searchFrom >= 0) {
			int indexOfPrefix = haystack.lastIndexOf(prefix, searchFrom);
			if (indexOfPrefix == -1) {
				return Optional.empty();
			}
			int opener = openerStart(haystack, indexOfPrefix);
			if (opener != -1 && !openerInLineComment(haystack, opener)) {
				String rest = haystack.substring(indexOfPrefix + prefix.length());
				int indexOfSuffix = rest.indexOf(suffix);
				if (indexOfSuffix != -1) {
					return Optional.of(new CommentScan(rest.substring(0, indexOfSuffix).trim(), indexOfPrefix));
				}
			}
			searchFrom = indexOfPrefix - 1;
		}
		return Optional.empty();
	}

	/**
	 * Start of the block-comment opener of the candidate at
	 * {@code indexOfPrefix}, or -1 when the key is not the first token in
	 * its comment. Only whitespace may sit between the opener and the key,
	 * and the opener may carry extra {@code *} decoration, as in the
	 * doc-style {@code /** DRAWBUFFERS:0 *}{@code /}: in GLSL that is an
	 * ordinary block comment with the key first, and the closing side
	 * already tolerates the extra star ({@code /* DRAWBUFFERS:0 **}{@code /}).
	 * Prose before the key, even ending in a star, is not an opener.
	 */
	private static int openerStart(String haystack, int indexOfPrefix) {
		int index = indexOfPrefix;
		while (index > 0 && Character.isWhitespace(haystack.charAt(index - 1))) {
			index--;
		}
		int stars = 0;
		while (index > 0 && haystack.charAt(index - 1) == '*') {
			index--;
			stars++;
		}
		if (stars == 0 || index == 0 || haystack.charAt(index - 1) != '/') {
			return -1;
		}
		return index - 1;
	}

	/**
	 * Whether the block-comment opener at {@code opener} is itself inside
	 * a {@code //} line comment, as in a commented-out directive:
	 * {@code // /* DRAWBUFFERS:12 *}{@code /}. Such an occurrence is not a
	 * directive, matching the bare {@code // DRAWBUFFERS:12} form this scan
	 * already skips. A {@code //} inside an earlier block comment does not
	 * count, and a candidate inside a block comment stays a directive:
	 * block-comment-declared directives are the pack convention.
	 */
	private static boolean openerInLineComment(String haystack, int opener) {

		int index = 0;
		while (index < opener) {
			if (haystack.startsWith("//", index)) {
				int lineEnd = haystack.indexOf('\n', index);
				if (lineEnd == -1 || lineEnd >= opener) {
					return true;
				}
				index = lineEnd + 1;
			} else if (haystack.startsWith("/*", index)) {
				int blockEnd = haystack.indexOf("*/", index + 2);
				if (blockEnd == -1 || blockEnd + 2 > opener) {
					// The candidate sits inside this block comment.
					return false;
				}
				index = blockEnd + 2;
			} else if (haystack.charAt(index) == '"') {
				int stringEnd = haystack.indexOf('"', index + 1);
				int lineEnd = haystack.indexOf('\n', index);
				if (stringEnd == -1 || (lineEnd != -1 && lineEnd < stringEnd)) {
					index++;
				} else {
					index = stringEnd + 1;
				}
			} else {
				index++;
			}
		}
		return false;
	}

	// Test code for directive parsing. It's a bit homegrown but it works.
	@SuppressWarnings("unused")
	private static class Tests {
		private static <T> void test(String name, T expected, Supplier<T> testCase) {
			T actual;

			try {
				actual = testCase.get();
			} catch (Exception e) {
				System.err.println("Test \"" + name + "\" failed with an exception:");
				e.printStackTrace();

				return;
			}

			if (!expected.equals(actual)) {
				System.err.println("Test \"" + name + "\" failed: Expected " + expected + ", got " + actual);
			} else {
				System.out.println("Test \"" + name + "\" passed");
			}
		}

		public static void main(String[] args) {
			test("normal text", Optional.empty(), () -> {
				String line = "Some normal text that doesn't contain a DRAWBUFFERS directive of any sort";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("partial directive", Optional.empty(), () -> {
				String line = "Some normal text that doesn't contain a /* DRAWBUFFERS: directive of any sort";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("bad spacing", Optional.of("321"), () -> {
				String line = "/*DRAWBUFFERS:321*/ OptiFine will detect this directive, but ShadersMod will not...";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("matchAtEnd", Optional.of("321"), () -> {
				String line = "A line containing a drawbuffers directive: /* DRAWBUFFERS:321 */";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("matchAtStart", Optional.of("31"), () -> {
				String line = "/* DRAWBUFFERS:31 */ This is a line containing a drawbuffers directive";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("matchInMiddle", Optional.of("31"), () -> {
				String line = "This is a line /* DRAWBUFFERS:31 */ containing a drawbuffers directive";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("emptyMatch", Optional.of(""), () -> {
				String line = "/* DRAWBUFFERS: */ This is a line containing an invalid but still matching drawbuffers directive";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("duplicates", Optional.of("3"), () -> {
				String line = "/* TEST:2 */ This line contains multiple directives, the last one should be used /* TEST:3 */";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});

			test("multi-line", Optional.of("It works"), () -> {
				String lines =
					"/* Here's a random comment line */\n" +
					"/* RENDERTARGETS:Duplicate handling? */\n" +
					"uniform sampler2D test;\n" +
					"/* RENDERTARGETS:Duplicate handling within a line? */ Let's see /* RENDERTARGETS:It works */\n";

				return CommentDirectiveParser.findDirective(lines, CommentDirective.Type.RENDERTARGETS).map(CommentDirective::getDirective);
			});

			// OptiFine finds this directive, but ShadersMod does not...
			test("bad spacing from BSL composite6", Optional.of("12"), () -> {
				String line = "    /*DRAWBUFFERS:12*/";

				return CommentDirectiveParser.findDirective(line, CommentDirective.Type.DRAWBUFFERS).map(CommentDirective::getDirective);
			});
		}
	}
}
