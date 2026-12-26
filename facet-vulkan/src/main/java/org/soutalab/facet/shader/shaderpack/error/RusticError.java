package org.soutalab.facet.shader.shaderpack.error;

import java.util.Objects;

public class RusticError {
	private final String severity;
	private final String message;
	private final String detailMessage;
	private final String file;
	private final int lineNumber;
	private final String badLine;

	public RusticError(String severity, String message, String detailMessage, String file, int lineNumber, String badLine) {
		// Frozen into the include-failure table and rendered later:
		// a null field stored here dies unnamed in toString (the
		// badLine caret repeat) exactly when the diagnostic is
		// shown. Refuse each by name at construction. An empty
		// badLine and a -1 lineNumber stay legal: the budget and
		// cycle errors use both.
		this.severity = Objects.requireNonNull(severity, "severity");
		this.message = Objects.requireNonNull(message, "message");
		this.detailMessage = Objects.requireNonNull(detailMessage, "detailMessage");
		this.file = Objects.requireNonNull(file, "file");
		this.lineNumber = lineNumber;
		this.badLine = Objects.requireNonNull(badLine, "badLine");
	}

	public String getSeverity() {
		return severity;
	}

	public String getMessage() {
		return message;
	}

	public String getDetailMessage() {
		return detailMessage;
	}

	public String getFile() {
		return file;
	}

	public int getLineNumber() {
		return lineNumber;
	}

	public String getBadLine() {
		return badLine;
	}

	@Override
	public String toString() {
		return severity + ": " + message + "\n"
			+ " --> " + file + ":" + lineNumber + "\n"
			+ "  |\n"
			+ "  | " + badLine + "\n"
			+ "  | " + "^".repeat(badLine.length()) + " " + detailMessage + "\n"
			+ "  |";
	}
}
