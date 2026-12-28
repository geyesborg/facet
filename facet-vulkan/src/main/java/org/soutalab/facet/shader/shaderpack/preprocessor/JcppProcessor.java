package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.shaderpack.StringPair;
import org.anarres.cpp.Feature;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.Preprocessor;
import org.anarres.cpp.StringLexerSource;
import org.anarres.cpp.Token;

import java.util.function.Supplier;

public class JcppProcessor {
	/**
	 * Preprocesses a GLSL source identified by the content hash of the file and every file it includes.
	 *
	 * <p>{@code source} is only called on a cache miss, so a warm entry skips include expansion and the shader pack
	 * workarounds. The key also carries the maximum GLSL version, because the workarounds are selected by it and a
	 * driver change must not serve a source prepared for another driver.
	 */
	public static String glslPreprocessSource(byte[] contentHash, Supplier<String> source, Iterable<StringPair> environmentDefines) {
		final PreprocessedSourceCache.Key cacheKey = PreprocessedSourceCache.key("glsl", contentHash, environmentDefines);
		PreprocessedSourceCache.variant(cacheKey, PackCompilerCapabilities.active().maxGlslVersion());

		final String cached = PreprocessedSourceCache.get(cacheKey);
		if (cached != null) {
			return cached;
		}

		final String preprocessed = glslPreprocessSource(source.get(), environmentDefines);
		PreprocessedSourceCache.put(cacheKey, preprocessed);

		return preprocessed;
	}

	/**
	 * Normalises spaced {@code # version} / {@code # extension} spellings and
	 * rewrites glued {@code #version} / {@code #extension} directives to the
	 * {@code #warning} markers jcpp reports back for hoisting, in that order.
	 * Package-private for the contract test.
	 */
	static String markVersionAndExtensionDirectives(String source) {
		// Each scan below only runs when the literal it cannot match
		// without is present: the spaced pattern needs the word
		// "version" or "extension", the glued splices need "#version"
		// and "#extension" respectively. The guards are exact necessary
		// conditions, checked in the original order on the updated
		// source, so a spaced directive normalised by the first scan is
		// still seen by the glued guard after it. A source with no
		// extension directive (the common case) skips that splice, and
		// one with neither word skips all three scans.
		// Whitespace between '#' and the directive name is legal GLSL
		// preprocessor spelling ("# version 330") and jcpp accepts it
		// for the directives it knows, but the marker rewrite below
		// only matches the glued spelling, so a spaced #version or
		// #extension reached jcpp raw and failed the whole source as
		// an unknown directive. Normalise the spaced form at line
		// start (where a directive must sit) to the glued form first;
		// the word boundary keeps "# versionX" refused, and hoisting,
		// inactive-branch and comment behaviour stay as they were.
		if (source.contains("version") || source.contains("extension")) {
			source = normalizeSpacedDirectives(source);
		}
		// The glued rewrite needs the same word boundary the spaced
		// normalisation above has: a plain prefix replace turned a
		// longer unknown directive into the marker warning, so
		// "#versionX 330" hoisted as "#version X 330" and
		// "#version330" silently repaired to "#version 330", while
		// the spaced "# versionX" stayed refused. Only a directive
		// name followed by whitespace, a comment, a line end or the
		// end of the source is rewritten; a longer name reaches jcpp
		// raw and is refused as unknown, like the spaced form.
		if (source.contains("#version")) {
			source = markGluedDirective(source, "#version",
					GlslCollectingListener.VERSION_MARKER);
		}
		if (source.contains("#extension")) {
			source = markGluedDirective(source, "#extension",
					GlslCollectingListener.EXTENSION_MARKER);
		}
		return source;
	}

	// One indexOf splice instead of the full-source regex replaceAll scan
	// the spaced normalisation used to run on every source mentioning
	// version or extension (nearly every shader, glued #version
	// included): jumping straight to each '#' and checking exactly the
	// old pattern's parts gives exactly its ruling. A '#' qualifies only
	// at a line start (source start or after a line terminator, with
	// only spaces/tabs before it on the line), followed by spaces/tabs,
	// then version or extension, then a space/tab, a line terminator
	// or the end of the source - so "# versionX", a mid-line
	// "# version", a form feed or non-breaking space in any of those
	// slots, and a longer name all stay verbatim, as they did. Only the
	// spaces/tabs between '#' and the name are removed; the leading
	// whitespace is kept, occurrences are consumed left to right
	// without rescanning, and a source with no qualifying occurrence
	// is returned unchanged.
	private static String normalizeSpacedDirectives(String source) {
		StringBuilder out = null;
		int copied = 0;
		int from = 0;
		while (true) {
			int at = source.indexOf('#', from);
			if (at < 0) {
				break;
			}
			int name = at + 1;
			while (name < source.length()
					&& (source.charAt(name) == ' ' || source.charAt(name) == '\t')) {
				name++;
			}
			int nameLength = 0;
			if (name > at + 1) {
				if (source.startsWith("version", name)) {
					nameLength = 7;
				} else if (source.startsWith("extension", name)) {
					nameLength = 9;
				}
			}
			int after = name + nameLength;
			if (nameLength > 0 && isSpacedDirectiveBoundary(source, after)
					&& isAtLineStart(source, at)) {
				if (out == null) {
					out = new StringBuilder(source.length());
				}
				out.append(source, copied, at + 1)
						.append(source, name, after);
				copied = after;
				from = after;
			} else {
				from = at + 1;
			}
		}
		if (out == null) {
			return source;
		}
		return out.append(source, copied, source.length()).toString();
	}

	private static boolean isAtLineStart(String source, int at) {
		int i = at - 1;
		while (i >= 0 && (source.charAt(i) == ' ' || source.charAt(i) == '\t')) {
			i--;
		}
		return i < 0 || isLineTerminator(source.charAt(i));
	}

	private static boolean isSpacedDirectiveBoundary(String source, int after) {
		if (after >= source.length()) {
			return true;
		}
		char next = source.charAt(after);
		return next == ' ' || next == '\t' || isLineTerminator(next);
	}

	private static boolean isLineTerminator(char c) {
		return c == '\n' || c == '\r' || c == '\u0085'
				|| c == '\u2028' || c == '\u2029';
	}

	// One indexOf splice instead of a full-source regex replaceAll scan
	// per glued directive: the old patterns were the literal directive
	// name plus a following-character lookahead, so jumping straight to
	// each literal occurrence and checking the character after it gives
	// exactly the old ruling. A name qualifies only when followed by
	// space, tab, CR, LF, form feed or vertical tab, by a comment opener
	// (/* or //), or by the end of the source - including the regex $
	// case of a lone final line terminator (NEL, LS or PS) after the
	// name. A longer name (#versionX, #version330, a non-breaking space
	// after the name) does not qualify and stays verbatim; occurrences
	// are consumed left to right without rescanning the marker, as
	// replaceAll did, and a source with no qualifying occurrence is
	// returned unchanged. Neither marker contains $ or a backslash, so
	// the old replacement-text interpretation never applied.
	private static String markGluedDirective(String source, String directive, String marker) {
		StringBuilder out = null;
		int copied = 0;
		int from = 0;
		while (true) {
			int at = source.indexOf(directive, from);
			if (at < 0) {
				break;
			}
			int after = at + directive.length();
			if (isGluedDirectiveBoundary(source, after)) {
				if (out == null) {
					out = new StringBuilder(source.length() + 32);
				}
				out.append(source, copied, at).append(marker);
				copied = after;
				from = after;
			} else {
				from = at + 1;
			}
		}
		if (out == null) {
			return source;
		}
		return out.append(source, copied, source.length()).toString();
	}

	private static boolean isGluedDirectiveBoundary(String source, int after) {
		if (after >= source.length()) {
			return true;
		}
		char next = source.charAt(after);
		if (next == ' ' || next == '\t' || next == '\r' || next == '\n'
				|| next == '\f' || next == '\u000B') {
			return true;
		}
		if (next == '/' && after + 1 < source.length()) {
			char second = source.charAt(after + 1);
			if (second == '*' || second == '/') {
				return true;
			}
		}
		// The old lookahead's $ also matched before a final line
		// terminator; CR and LF are already accepted above, so only a
		// lone final NEL, LS or PS remains.
		return after == source.length() - 1
				&& (next == '\u0085' || next == '\u2028' || next == '\u2029');
	}

	// Derived from GlShader from Canvas, licenced under LGPL
	public static String glslPreprocessSource(String source, Iterable<StringPair> environmentDefines) {
		if (source.contains(GlslCollectingListener.VERSION_MARKER)
				|| source.contains(GlslCollectingListener.EXTENSION_MARKER)) {
			throw new RuntimeException("Some shader author is trying to exploit internal Iris implementation details, stop!");
		}

		// Note: This is an absolutely awful hack. But JCPP's lack of extensibility leaves me with no choice...
		//       We should write our own preprocessor at some point to avoid this.
		//
		// Why are we doing this awful hack instead of just using the preprocessor like a normal person? Because it lets
		// us only hoist #extension directives if they're actually used. This is needed for shader packs written on
		// lenient drivers that allow #extension directives to be placed anywhere to work on strict drivers like Mesa
		// that require #extension directives to occur at the top.
		//
		// TODO: This allows #version to not appear as the first non-comment non-whitespace thing in the file.
		//       That's not the behavior we want. If you're reading this, don't rely on this behavior.
		source = markVersionAndExtensionDirectives(source);
		source = source.replace("\u0000", "");

		GlslCollectingListener listener = new GlslCollectingListener();

		@SuppressWarnings("resource")
		final Preprocessor pp = new Preprocessor();

		// Add the values of the environment defines without actually modifying the source code
		// of the shader program, one step down the road of having accurate line number reporting
		// in errors...
		try {
			for (StringPair envDefine : environmentDefines) {
				pp.addMacro(envDefine.getKey(), envDefine.getValue());
			}
		} catch (LexerException e) {
			throw new RuntimeException("Unexpected LexerException processing macros", e);
		}

		pp.setListener(listener);
		pp.addInput(new StringLexerSource(source, true));
		pp.addFeature(Feature.KEEPCOMMENTS);

		final StringBuilder builder = new StringBuilder();

		try {
			for (;;) {
				final Token tok = pp.token();
				if (tok == null) break;
				if (tok.getType() == Token.EOF) break;
				builder.append(tok.getText());
			}
		} catch (final Exception e) {
			throw new RuntimeException("GLSL source pre-processing failed", e);
		}

		// BH20-C4, the GLSL side of the same defect the properties fix closed:
		// jcpp 1.4.14 reports directive failures (#error, a bad #define, a
		// missing #include, a broken #if) to the listener instead of throwing,
		// and DefaultPreprocessorListener only counts them - so the token loop
		// above completes "successfully" over a source whose failing lines were
		// dropped, and the partial result used to be returned (and cached by
		// the caller) as if nothing had happened. Fail on any counted error,
		// naming the first one; the marker warnings GlslCollectingListener
		// intercepts are warnings, never errors, so they cannot trip this.
		if (listener.getErrors() > 0) {
			throw new RuntimeException("GLSL source pre-processing failed: "
					+ listener.getErrors() + " preprocessor error(s), first: " + listener.firstError());
		}

		builder.append("\n");

		source = listener.collectLines() + builder;

		return source;
	}
}
