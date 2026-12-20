package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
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
		if (graph.getNodes().get(path) == null) {
			return null;
		}
		// Explicit-stack version of the recursive digest: each frame pauses at
		// an #include line while the included file's frame runs, so the digest
		// byte order and per-file caching are unchanged, but a deep-but-valid
		// include chain no longer consumes call stack per level.
		List<HashFrame> stack = new ArrayList<>();
		stack.add(new HashFrame(path, graph.getNodes().get(path)));
		byte[] completed = null;
		while (!stack.isEmpty()) {
			HashFrame frame = stack.get(stack.size() - 1);
			if (completed != null) {
				frame.digest.update(completed);
				completed = null;
			}
			if (frame.index >= frame.lines.size()) {
				stack.remove(stack.size() - 1);
				completed = frame.digest.digest();
				if (!stack.isEmpty()) {
					byte[] previous = hashes.putIfAbsent(frame.path, completed);
					if (previous != null) {
						completed = previous;
					}
				}
				continue;
			}
			int i = frame.index++;
			AbsolutePackPath include = frame.includes.get(i);
			if (include != null) {
				frame.digest.update((byte) 1);
				byte[] cached = hashes.get(include);
				if (cached != null) {
					frame.digest.update(cached);
				} else {
					FileNode includedNode = graph.getNodes().get(include);
					Objects.requireNonNull(includedNode);
					stack.add(new HashFrame(include, includedNode));
				}
			} else {
				// A line cannot contain '\n' and an include is a fixed-length digest, so the encoding is unambiguous.
				frame.digest.update((byte) 0);
				frame.digest.update(frame.lines.get(i).getBytes(StandardCharsets.UTF_8));
				frame.digest.update((byte) '\n');
			}
		}
		return completed;
	}

	private static final class HashFrame {
		final AbsolutePackPath path;
		final ImmutableList<String> lines;
		final ImmutableMap<Integer, AbsolutePackPath> includes;
		final MessageDigest digest;
		int index;

		HashFrame(AbsolutePackPath path, FileNode node) {
			this.path = path;
			this.lines = node.getLines();
			this.includes = node.getIncludes();
			try {
				this.digest = MessageDigest.getInstance("SHA-256");
			} catch (NoSuchAlgorithmException e) {
				throw new IllegalStateException("SHA-256 is required for shader source hashing", e);
			}
		}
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
		if (graph.getNodes().get(path) == null) {
			return null;
		}
		// Explicit-stack version of the recursive expansion: each frame pauses
		// at an #include line while the included file's frame runs, so line
		// order, per-file caching and the expansion-budget checks (charged in
		// the same order, against the same path) are unchanged, but a
		// deep-but-valid include chain no longer consumes call stack per level.
		// IncludeGraph rejects every cycle before this point, so this terminates.
		List<ProcessFrame> stack = new ArrayList<>();
		stack.add(new ProcessFrame(path, graph.getNodes().get(path)));
		ImmutableList<String> completed = null;
		AbsolutePackPath completedPath = null;
		while (!stack.isEmpty()) {
			ProcessFrame frame = stack.get(stack.size() - 1);
			if (completed != null) {
				frame.expandedCount += completed.size();
				// The cached expansion's character count, charged on every repetition: sharing the
				// line objects keeps this list small, but the caller joins every repetition.
				frame.expandedCharCount += Objects.requireNonNull(expandedChars.get(completedPath));
				checkExpansionBudget(frame.path, frame.expandedCount, frame.expandedCharCount);
				frame.builder.addAll(completed);
				completed = null;
				completedPath = null;
			}
			if (frame.index >= frame.lines.size()) {
				stack.remove(stack.size() - 1);
				expandedChars.put(frame.path, frame.expandedCharCount);
				completed = frame.builder.build();
				completedPath = frame.path;
				if (!stack.isEmpty()) {
					ImmutableList<String> previous = cache.putIfAbsent(frame.path, completed);
					if (previous != null) {
						completed = previous;
					}
				}
				continue;
			}
			int i = frame.index++;
			AbsolutePackPath include = frame.includes.get(i);
			if (include != null) {
				ImmutableList<String> cached = cache.get(include);
				if (cached != null) {
					completed = cached;
					completedPath = include;
				} else {
					FileNode includedNode = graph.getNodes().get(include);
					Objects.requireNonNull(includedNode);
					stack.add(new ProcessFrame(include, includedNode));
				}
			} else {
				frame.expandedCount++;
				frame.expandedCharCount += frame.lines.get(i).length() + 1L;
				checkExpansionBudget(frame.path, frame.expandedCount, frame.expandedCharCount);
				frame.builder.add(frame.lines.get(i));
			}
		}
		return completed;
	}

	private static final class ProcessFrame {
		final AbsolutePackPath path;
		final ImmutableList<String> lines;
		final ImmutableMap<Integer, AbsolutePackPath> includes;
		final ImmutableList.Builder<String> builder = ImmutableList.builder();
		int expandedCount;
		long expandedCharCount;
		int index;

		ProcessFrame(AbsolutePackPath path, FileNode node) {
			this.path = path;
			this.lines = node.getLines();
			this.includes = node.getIncludes();
		}
	}
}
