package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public class IncludeProcessor {
	private final IncludeGraph graph;
	private final Map<AbsolutePackPath, ImmutableList<String>> cache;
	private final Map<AbsolutePackPath, Long> expandedChars;
	private final Map<AbsolutePackPath, byte[]> hashes;

	public IncludeProcessor(IncludeGraph graph) {
		this.graph = graph;
		this.cache = new ConcurrentHashMap<>();
		this.expandedChars = new ConcurrentHashMap<>();
		this.hashes = new ConcurrentHashMap<>();
	}

	/**
	 * Returns a digest of a file and every file it includes, recursively.
	 *
	 * <p>The graph this processor was built from already has shader pack options applied, so a changed option
	 * changes the hash. This is what lets the preprocessing cache key GLSL sources on their content instead of
	 * expanding every include just to find out whether the result is already known. A null return means the file
	 * is not part of the graph.
	 */
	public byte[] getIncludedFileHash(AbsolutePackPath path) {
		byte[] hash = hashes.get(path);

		if (hash == null) {
			hash = hash(path);

			if (hash == null) {
				return null;
			}

			final byte[] previous = hashes.putIfAbsent(path, hash);

			if (previous != null) {
				hash = previous;
			}
		}

		return hash.clone();
	}

	private byte[] hash(AbsolutePackPath path) {
		final FileNode fileNode = graph.getNodes().get(path);

		if (fileNode == null) {
			return null;
		}

		final MessageDigest digest;

		try {
			digest = MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 is required for shader source hashing", e);
		}

		final ImmutableList<String> lines = fileNode.getLines();
		final ImmutableMap<Integer, AbsolutePackPath> includes = fileNode.getIncludes();

		// A line cannot contain '\n' and an include is a fixed-length digest, so the encoding is unambiguous.
		for (int i = 0; i < lines.size(); i++) {
			final AbsolutePackPath include = includes.get(i);

			if (include != null) {
				digest.update((byte) 1);
				digest.update(Objects.requireNonNull(getIncludedFileHash(include)));
			} else {
				digest.update((byte) 0);
				digest.update(lines.get(i).getBytes(StandardCharsets.UTF_8));
				digest.update((byte) '\n');
			}
		}

		return digest.digest();
	}

	public ImmutableList<String> getIncludedFile(AbsolutePackPath path) {
		ImmutableList<String> lines = cache.get(path);

		if (lines == null) {
			lines = process(path);

			if (lines != null) {
				final ImmutableList<String> previous = cache.putIfAbsent(path, lines);

				if (previous != null) {
					lines = previous;
				}
			}
		}

		return lines;
	}

	/**
	 * R-330 (#429 §8-5): maximum total lines permitted after recursive include
	 * expansion for a single root shader file, preventing DAG include bombs
	 * (exponential expansion without cycles) from exhausting heap memory.
	 */
	public static final int MAX_EXPANDED_LINES = 500_000;

	/**
	 * Character counterpart of {@link #MAX_EXPANDED_LINES}: a diamond of includes over one long line stays
	 * inside the line cap while the joined source grows without bound, and the graph load budget charges
	 * each file once no matter how often expansion repeats it. 64M characters is a quarter of the graph
	 * load budget's total-character cap and allows 128 characters per line at the line cap (the graph
	 * budget assumes ~64), so a legitimate program never trips it, while the join it bounds stays a
	 * fixed, named refusal instead of an int-overflow or OOM in the caller.
	 */
	public static final long MAX_EXPANDED_CHARS = 67_108_864L;

	private int maxExpandedLines = MAX_EXPANDED_LINES;
	private long maxExpandedChars = MAX_EXPANDED_CHARS;

	public IncludeProcessor setMaxExpandedLines(int limit) {
		this.maxExpandedLines = Math.max(1, limit);
		return this;
	}

	public IncludeProcessor setMaxExpandedChars(long limit) {
		this.maxExpandedChars = Math.max(1, limit);
		return this;
	}

	private void checkExpansionBudget(AbsolutePackPath path, int expandedLines, long expandedCharCount) {
		if (expandedLines > maxExpandedLines) {
			throw new IllegalStateException(
					"Shader include expansion budget exceeded for " + path.getPathString()
							+ " (" + expandedLines + " > " + maxExpandedLines + " lines)");
		}
		if (expandedCharCount > maxExpandedChars) {
			throw new IllegalStateException(
					"Shader include expansion budget exceeded for " + path.getPathString()
							+ " (" + expandedCharCount + " > " + maxExpandedChars + " characters)");
		}
	}

	private ImmutableList<String> process(AbsolutePackPath path) {
		FileNode fileNode = graph.getNodes().get(path);

		if (fileNode == null) {
			return null;
		}

		ImmutableList.Builder<String> builder = ImmutableList.builder();

		ImmutableList<String> lines = fileNode.getLines();
		ImmutableMap<Integer, AbsolutePackPath> includes = fileNode.getIncludes();
		int expandedCount = 0;
		long expandedCharCount = 0;

		for (int i = 0; i < lines.size(); i++) {
			AbsolutePackPath include = includes.get(i);

			if (include != null) {
				// IncludeGraph rejects every cycle before this point, so the recursion below terminates.
				ImmutableList<String> included = Objects.requireNonNull(getIncludedFile(include));
				expandedCount += included.size();
				// The cached expansion's character count, charged on every repetition: sharing the
				// line objects keeps this list small, but the caller joins every repetition.
				expandedCharCount += Objects.requireNonNull(expandedChars.get(include));
				checkExpansionBudget(path, expandedCount, expandedCharCount);
				builder.addAll(included);
			} else {
				expandedCount++;
				expandedCharCount += lines.get(i).length() + 1L;
				checkExpansionBudget(path, expandedCount, expandedCharCount);
				builder.add(lines.get(i));
			}
		}

		expandedChars.put(path, expandedCharCount);
		return builder.build();
	}
}
