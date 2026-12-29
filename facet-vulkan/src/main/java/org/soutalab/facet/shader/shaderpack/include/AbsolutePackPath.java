package org.soutalab.facet.shader.shaderpack.include;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

// TODO: Write tests for this
public class AbsolutePackPath {
	private final String path;

	private AbsolutePackPath(String absolute) {
		this.path = absolute;
	}

	public static AbsolutePackPath fromAbsolutePath(String absolutePath) {
		return new AbsolutePackPath(normalizeAbsolutePath(absolutePath));
	}

	public Optional<AbsolutePackPath> parent() {
		if (path.equals("/")) {
			return Optional.empty();
		}

		int lastSlash = path.lastIndexOf('/');
		if (lastSlash <= 0) {
			return Optional.of(new AbsolutePackPath("/"));
		}

		return Optional.of(new AbsolutePackPath(path.substring(0, lastSlash)));
	}

	public AbsolutePackPath resolve(String path) {
		// Windows-authored packs spell includes with backslashes
		// ("..\lib\common.glsl"); fold them onto '/' so both spellings
		// are one path and ".." segments normalise (and clamp at the
		// pack root) instead of staying a literal segment that only
		// the host filesystem would interpret.
		path = path.replace('\\', '/');

		if (path.startsWith("/")) {
			return fromAbsolutePath(path);
		}

		String merged;

		if (!this.path.endsWith("/") && !path.startsWith("/")) {
			merged = this.path + "/" + path;
		} else {
			merged = this.path + path;
		}

		return fromAbsolutePath(merged);
	}

	public Path resolved(Path root) {
		if (path.equals("/")) {
			return root;
		}

		return root.resolve(path.substring(1));
	}

	private static String normalizeAbsolutePath(String path) {
		path = path.replace('\\', '/');

		if (!path.startsWith("/")) {
			throw new IllegalArgumentException("Not an absolute path: " + path);
		}

		// Most include paths are already normalized, so scan the
		// segments first and return the path itself when none is
		// empty, "." or ".." (the root included): no builder, no
		// segment appends, no copy. At the first segment that does
		// need rewriting, seed the builder with the validated prefix
		// and keep walking the same scan from there, so a dot-segment
		// path pays for one segment walk, not a guard scan plus a
		// rebuild. Empty and "." segments drop, ".." pops the last
		// kept segment (clamped at the root), and kept segments
		// append from their bounds, exactly as the rebuild before.
		int length = path.length();
		if (length == 1) {
			return path;
		}
		StringBuilder normalized = null;
		int start = 1;
		while (start <= length) {
			int slash = path.indexOf('/', start);
			int end = slash < 0 ? length : slash;
			int segment = end - start;
			boolean dot = segment == 1 && path.charAt(start) == '.';
			boolean dotDot = segment == 2 && path.charAt(start) == '.'
					&& path.charAt(start + 1) == '.';
			if (normalized == null && (segment == 0 || dot || dotDot)) {
				normalized = new StringBuilder();
				if (start > 1) {
					normalized.append(path, 0, start - 1);
				}
			}
			if (normalized != null) {
				if (dotDot) {
					if (normalized.length() > 0) {
						int lastSlash = normalized.lastIndexOf("/");
						if (lastSlash >= 0) {
							normalized.setLength(lastSlash);
						}
					}
				} else if (segment > 0 && !dot) {
					normalized.append('/');
					normalized.append(path, start, end);
				}
			}
			if (slash < 0) {
				break;
			}
			start = slash + 1;
		}

		if (normalized == null) {
			return path;
		}
		return normalized.isEmpty() ? "/" : normalized.toString();
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (o == null || getClass() != o.getClass()) return false;
		AbsolutePackPath that = (AbsolutePackPath) o;
		return Objects.equals(path, that.path);
	}

	@Override
	public int hashCode() {
		return Objects.hash(path);
	}

	@Override
	public String toString() {
		return "AbsolutePackPath {" + getPathString() + "}";
	}

	public String getPathString() {
		return path;
	}
}
