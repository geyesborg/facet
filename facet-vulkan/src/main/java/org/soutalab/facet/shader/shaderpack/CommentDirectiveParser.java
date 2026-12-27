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

		// One forward pass: candidates in source order, keeping the last
		// live one that is complete. A candidate is complete when a "*/"
		// follows its key, which is exactly when its key ends at or before
		// the last "*/" in the source; its value then runs to the first
		// "*/" after the key, or to a later "/*" inside the same comment:
		// block comments do not nest, so such an opener is prose after
		// the value, not part of it (#4600). The lexical scanner
		// classifies each opener
		// once, carrying its line-comment / block-comment / string state
		// forward, instead of rescanning from offset 0 per candidate:
		// that rescan made the scan quadratic in line-commented-out
		// directives (// /* DRAWBUFFERS:0 */ repeated), per directive key.
		int lastSuffix = haystack.lastIndexOf("*/");
		if (lastSuffix == -1) {
			return Optional.empty();
		}
		OpenerScanner scanner = new OpenerScanner(haystack);
		int lastOpener = -1;
		int best = -1;
		int searchFrom = 0;
		while (true) {
			int indexOfPrefix = haystack.indexOf(prefix, searchFrom);
			if (indexOfPrefix == -1 || indexOfPrefix + prefix.length() > lastSuffix) {
				break;
			}
			int opener = openerStart(haystack, indexOfPrefix);
			if (opener != -1) {
				if (opener < lastOpener) {
					// Openers increase with candidates for any ordinary
					// directive key; a key starting with whitespace or
					// '*' could break that, so restart rather than
					// classify from stale scanner state.
					scanner = new OpenerScanner(haystack);
				}
				lastOpener = opener;
				if (!scanner.openerCommentedOut(opener)) {
					best = indexOfPrefix;
				}
			}
			searchFrom = indexOfPrefix + 1;
		}
		if (best == -1) {
			return Optional.empty();
		}
		int valueStart = best + prefix.length();
		int indexOfSuffix = haystack.indexOf("*/", valueStart);
		int innerOpener = haystack.indexOf("/*", valueStart);
		if (innerOpener != -1 && innerOpener < indexOfSuffix) {
			indexOfSuffix = innerOpener;
		}
		// Trim the value bounds in place: cutting the value out first
		// and trimming that copy copied it twice whenever it was padded
		// (the usual "KEY:value */" spelling), per directive lookup.
		String value = trimAsciiWhitespace(haystack, valueStart, indexOfSuffix);
		return Optional.of(new CommentScan(value, best));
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
		while (index > 0 && isAsciiWhitespace(haystack.charAt(index - 1))) {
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

	// GLSL whitespace is ASCII. Character.isWhitespace also accepts
	// Unicode spaces (em/ideographic/line-separator, ...) and the
	// FS-GS-RS-US controls, and String.trim strips every control at
	// or below space, so a directive padded with either landed as
	// live even though no shader line can write that separator.
	private static boolean isAsciiWhitespace(char character) {
		return character == ' ' || character == '\t' || character == '\n'
				|| character == '\r' || character == '\u000B' || character == '\f';
	}

	private static String trimAsciiWhitespace(String value, int start, int end) {
		while (start < end && isAsciiWhitespace(value.charAt(start))) {
			start++;
		}
		while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
			end--;
		}
		return value.substring(start, end);
	}

	/**
	 * Whether a block-comment opener is itself commented out: inside a
	 * {@code //} line comment ({@code // /* DRAWBUFFERS:12 *}{@code /}),
	 * inside an earlier block comment ({@code /* note /* DRAWBUFFERS:12
	 * *}{@code /}, or a directive wrapped in one to disable it), or inside
	 * a string. GLSL block comments do not nest, so the inner opener is
	 * prose in the outer comment, not a directive of its own; such an
	 * occurrence is not a directive, matching the bare
	 * {@code // DRAWBUFFERS:12} form this scan already skips. A
	 * {@code //} inside an earlier block comment does not count, and a
	 * candidate whose own opener is at top level stays a directive:
	 * block-comment-declared directives are the pack convention.
	 * <p>
	 * Queries must arrive with non-decreasing opener offsets (the caller
	 * restarts the scanner otherwise): the scan state - position, the
	 * region it last jumped over, and the next newline - only moves
	 * forward, so classifying every opener in a source costs one pass
	 * over it in total.
	 */
	private static final class OpenerScanner {
		private final String haystack;
		private int index;
		// The line/block/string region the scan last jumped over: openers
		// before regionEnd sit inside it and share its classification;
		// scanning resumes at resumeIndex once a query passes it.
		private int regionEnd = -1;
		private boolean regionCommentedOut;
		private int resumeIndex;
		// First line break at or after the last position it was computed
		// for, -1 when none remains, -2 before first use. Cached so string
		// handling does not rescan to end-of-line per quote.
		private int nextLineBreak = -2;

		OpenerScanner(String haystack) {
			this.haystack = haystack;
		}

		boolean openerCommentedOut(int opener) {
			if (regionEnd != -1) {
				if (opener < regionEnd) {
					return regionCommentedOut;
				}
				index = resumeIndex;
				regionEnd = -1;
			}
			while (index < opener) {
				if (haystack.startsWith("//", index)) {
					int lineEnd = lineBreakFrom(index);
					if (lineEnd == -1 || lineEnd >= opener) {
						regionEnd = lineEnd == -1 ? haystack.length() : lineEnd;
						regionCommentedOut = true;
						resumeIndex = lineEnd == -1 ? haystack.length() : lineEnd + 1;
						return true;
					}
					index = lineEnd + 1;
				} else if (haystack.startsWith("/*", index)) {
					int blockEnd = haystack.indexOf("*/", index + 2);
					if (blockEnd == -1 || blockEnd + 2 > opener) {
						regionEnd = blockEnd == -1 ? haystack.length() : blockEnd + 2;
						regionCommentedOut = true;
						resumeIndex = regionEnd;
						return true;
					}
					index = blockEnd + 2;
				} else if (haystack.charAt(index) == '"') {
					int stringEnd = haystack.indexOf('"', index + 1);
					int lineEnd = lineBreakFrom(index);
					if (stringEnd == -1 || (lineEnd != -1 && lineEnd < stringEnd)) {
						index++;
					} else if (stringEnd + 1 > opener) {
						regionEnd = stringEnd + 1;
						regionCommentedOut = true;
						resumeIndex = regionEnd;
						return true;
					} else {
						index = stringEnd + 1;
					}
				} else {
					index++;
				}
			}
			return false;
		}

		// A line comment ends at any line break, not only '\n': shader
		// sources are read raw, so a CR-only (or CR-separated) file would
		// otherwise swallow every directive after the first '//' as
		// commented out. Same terminator set ConstDirectiveParser uses.
		private int lineBreakFrom(int from) {
			if (nextLineBreak != -1 && nextLineBreak < from) {
				nextLineBreak = -1;
				for (int i = from; i < haystack.length(); i++) {
					if (isLineBreak(haystack.charAt(i))) {
						nextLineBreak = i;
						break;
					}
				}
			}
			return nextLineBreak;
		}

		private static boolean isLineBreak(char c) {
			return c == '\n' || c == '\r' || c == '\u000B' || c == '\f' || c == '\u0085' || c == '\u2028' || c == '\u2029';
		}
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
