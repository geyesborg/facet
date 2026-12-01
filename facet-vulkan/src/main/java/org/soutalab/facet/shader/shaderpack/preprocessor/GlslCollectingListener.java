package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.anarres.cpp.DefaultPreprocessorListener;
import org.anarres.cpp.LexerException;
import org.anarres.cpp.Source;

public class GlslCollectingListener extends DefaultPreprocessorListener {
	public static final String VERSION_MARKER = "#warning IRIS_JCPP_GLSL_VERSION";
	public static final String EXTENSION_MARKER = "#warning IRIS_JCPP_GLSL_EXTENSION";

	private final StringBuilder builder;

	/** The first preprocessor error, formatted as the default listener prints it; null while none was reported. */
	private String firstError;

	public GlslCollectingListener() {
		this.builder = new StringBuilder();
	}

	@Override
	public void handleError(Source source, int line, int column, String msg) throws LexerException {
		// Recorded, not just counted: JcppProcessor fails the source on the
		// error count and names this first error as the cause.
		if (firstError == null) {
			firstError = source.getName() + ":" + line + ":" + column + ": error: " + msg;
		}

		super.handleError(source, line, column, msg);
	}

	/** The first preprocessor error reported to this listener, or null when there was none. */
	public String firstError() {
		return firstError;
	}

	@Override
	public void handleWarning(Source source, int line, int column, String msg) throws LexerException {
		if (msg.startsWith(VERSION_MARKER)) {
			builder.append(msg.replace(VERSION_MARKER, "#version "));
			builder.append('\n');
		} else if (msg.startsWith(EXTENSION_MARKER)) {
			builder.append(msg.replace(EXTENSION_MARKER, "#extension "));
			builder.append('\n');
		} else {
			super.handleWarning(source, line, column, msg);
		}
	}

	public String collectLines() {
		return builder.toString();
	}
}
