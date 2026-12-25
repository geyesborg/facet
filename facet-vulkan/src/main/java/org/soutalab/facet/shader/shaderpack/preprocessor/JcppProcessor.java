package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.shaderpack.StringPair;
import org.anarres.cpp.Feature;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.Preprocessor;
import org.anarres.cpp.StringLexerSource;
import org.anarres.cpp.Token;

import java.util.function.Supplier;
import java.util.regex.Pattern;

public class JcppProcessor {
	// The three directive-marker rewrites in markVersionAndExtensionDirectives,
	// compiled once instead of on every GLSL source preprocessed (one set of
	// compiles per cache-miss shader source in a pack load). Pattern is
	// immutable and each call takes its own Matcher, so nothing here has to
	// stay in sync with another system; the regex texts and replacements are
	// exactly the inline replaceAll calls they replace.
	private static final Pattern SPACED_DIRECTIVE_PATTERN = Pattern.compile(
			"(?m)^([ \\t]*)#[ \\t]+(version|extension)(?=[ \\t]|$)");
	private static final Pattern VERSION_DIRECTIVE_PATTERN = Pattern.compile(
			"#version(?=[ \\t\\r\\n\\f\\u000B]|/[*]|//|$)");
	private static final Pattern EXTENSION_DIRECTIVE_PATTERN = Pattern.compile(
			"#extension(?=[ \\t\\r\\n\\f\\u000B]|/[*]|//|$)");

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
	 * Package-private for the contract test; the patterns above are the exact
	 * texts the inline {@code replaceAll} calls compiled per source before.
	 */
	static String markVersionAndExtensionDirectives(String source) {
		// Each scan below only runs when the literal its pattern cannot
		// match without is present: the spaced pattern needs the word
		// "version" or "extension", the glued patterns need "#version"
		// and "#extension" respectively. The guards are exact necessary
		// conditions, checked in the original order on the updated
		// source, so a spaced directive normalised by the first scan is
		// still seen by the glued guard after it. A source with no
		// extension directive (the common case) skips that full-source
		// regex scan, and one with neither word skips all three.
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
			source = SPACED_DIRECTIVE_PATTERN.matcher(source).replaceAll("$1#$2");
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
			source = VERSION_DIRECTIVE_PATTERN.matcher(source)
					.replaceAll(GlslCollectingListener.VERSION_MARKER);
		}
		if (source.contains("#extension")) {
			source = EXTENSION_DIRECTIVE_PATTERN.matcher(source)
					.replaceAll(GlslCollectingListener.EXTENSION_MARKER);
		}
		return source;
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
