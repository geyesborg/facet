package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import java.util.concurrent.ForkJoinWorkerThread;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.error.RusticError;
import org.soutalab.facet.shader.shaderpack.transform.line.LineTransform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * A directed graph data structure that holds the loaded source of all shader programs
 * and the files included by each source file. Each node / vertex in the graph
 * corresponds to a single file in the shader pack, and each edge / connection
 * corresponds to an {@code #include} directive on a given line.
 *
 * <p>Using a proper graph representation allows us to apply existing and
 * efficient algorithms with well-known properties to various tasks and
 * transformations necessary during shader pack loading. We receive a number of
 * immediate benefits from using a graph-based representation:</p>
 *
 * <ul>
 *     <li>Each file is read exactly one time, and it is only necessary to
 *         parse #include directives from a file once. This ensures efficient
 *         IO.
 *         </li>
 *     <li>Deferring the processing of inclusions allows transformers that only
 *         need to replace single lines at a time to operate more efficiently,
 *         avoiding processing lines duplicated across many files more than
 *         necessary.
 *         </li>
 *     <li>As a result, our shader configuration system is able to process and
 *         apply options much more efficiently than a naive one operating on
 *         included files only, allowing many operations to scale much more
 *         nicely, especially in the common case of shader pack authors having
 *         a single large settings file defining every config option that is
 *         then included in every shader program in the pack.
 *         </li>
 *     <li>Deferred processing of inclusions also allows the shader pack loader
 *         to reason about cyclic inclusions, allowing us to remove the
 *         arbitrary file include depth limit, and avoid stack overflows due to
 *         infinite recursion that a naive implementation might be subject to.
 *         </li>
 * </ul>
 */
public class IncludeGraph {
	/**
	 * Total-work budget for one pack load (#429 section 8-5). A shader pack is downloaded content, so the
	 * loader's work must be bounded even for a huge legitimate pack: without a budget, the number of files
	 * pulled in, their total lines and characters, and the number of #include directives resolved all grow
	 * without bound on pathological input. The only pre-existing cap in the loading path was a cache entry
	 * count ({@code PreprocessedSourceCache.MAX_ENTRIES} = 2048), which bounds a cache, not work.
	 *
	 * <p>The values are generous multiples of the loader's own scales, so a legitimate pack never trips
	 * them: the starting program names are generated from the program id enums (hundreds of names per
	 * dimension folder, scanned across the root and every dimension folder), and the file budget is 4x the
	 * cache-entry scale. The line and character budgets sit in the same region (4,000,000 lines at an
	 * assumed ~64 characters per line is ~256M characters), and the character budget is also a hard memory
	 * sanity bound: every character is held as a UTF-16 code unit, so 2^28 characters is at least 512 MiB
	 * of line storage alone. The include budget allows ~122 directives for every file in the file budget,
	 * far beyond any real pack's fan-out.
	 *
	 * <p>Exceeding any budget is a normal load failure, not an error: the breach is recorded in the graph's
	 * failures (see {@link #getFailures()}), which the caller already turns into a failed pack load, and a
	 * log line names the budget and its value. Loading stops at the breach; the partial graph is discarded
	 * by the caller along with the rest of the failed load.
	 */
	static final class LoadBudget {
		static final int MAX_FILES = 8192;
		static final long MAX_TOTAL_LINES = 4_000_000L;
		static final long MAX_TOTAL_CHARS = 268_435_456L;
		static final long MAX_INCLUDE_RESOLUTIONS = 1_000_000L;

		final int maxFiles;
		final long maxTotalLines;
		final long maxTotalChars;
		final long maxIncludeResolutions;

		LoadBudget(int maxFiles, long maxTotalLines, long maxTotalChars, long maxIncludeResolutions) {
			this.maxFiles = maxFiles;
			this.maxTotalLines = maxTotalLines;
			this.maxTotalChars = maxTotalChars;
			this.maxIncludeResolutions = maxIncludeResolutions;
		}

		static final LoadBudget DEFAULT = new LoadBudget(MAX_FILES, MAX_TOTAL_LINES, MAX_TOTAL_CHARS,
			MAX_INCLUDE_RESOLUTIONS);
	}

	private final ImmutableMap<AbsolutePackPath, FileNode> nodes;
	private final ImmutableMap<AbsolutePackPath, RusticError> failures;

	private IncludeGraph(ImmutableMap<AbsolutePackPath, FileNode> nodes,
						 ImmutableMap<AbsolutePackPath, RusticError> failures) {
		this.nodes = nodes;
		this.failures = failures;
	}

	public IncludeGraph(Path root, ImmutableList<AbsolutePackPath> startingPaths) {
		this(root, startingPaths, LoadBudget.DEFAULT);
	}

	IncludeGraph(Path root, ImmutableList<AbsolutePackPath> startingPaths, LoadBudget budget) {
		Map<AbsolutePackPath, AbsolutePackPath> cameFrom = new HashMap<>();
		Map<AbsolutePackPath, Integer> lineNumberInclude = new HashMap<>();

		Map<AbsolutePackPath, FileNode> nodes = new HashMap<>();
		Map<AbsolutePackPath, RusticError> failures = new HashMap<>();

		List<AbsolutePackPath> queue = new ArrayList<>(startingPaths);
		Set<AbsolutePackPath> seen = new HashSet<>(startingPaths);

		// Load budget accounting (#429 section 8-5, see LoadBudget). A breach stops the walk and is
		// recorded in failures like any other unresolvable include, so the caller fails the pack load.
		long totalLines = 0;
		long totalChars = 0;
		long includeResolutions = 0;
		boolean budgetBreached = false;

		if (seen.size() > budget.maxFiles) {
			AbsolutePackPath over = startingPaths.get(budget.maxFiles);
			failures.put(over, budgetError(over, "file count", seen.size(), budget.maxFiles,
				over.getPathString(), 1, ""));
			budgetBreached = true;
		}

		Map<AbsolutePackPath, CompletableFuture<ReadResult>> reads = new HashMap<>();
		for (AbsolutePackPath start : startingPaths) {
			reads.put(start, readLater(root, start));
		}

		while (!queue.isEmpty() && !budgetBreached) {
			AbsolutePackPath next = queue.remove(queue.size() - 1);

			final ReadResult read = reads.remove(next).join();
			final IOException e = read.failure();

			if (e != null) {
				AbsolutePackPath src = cameFrom.get(next);

				if (src == null) {
					throw new RuntimeException("unexpected error: failed to read " + next.getPathString(), e);
				}

				String topLevelMessage;
				String detailMessage;

				if (e instanceof NoSuchFileException) {
					topLevelMessage = "failed to resolve #include directive";
					detailMessage = "file not found";
				} else {
					topLevelMessage = "unexpected I/O error while resolving #include directive: " + e;
					detailMessage = "IO error";
				}

				String badLine = nodes.get(src).getLines().get(lineNumberInclude.get(next)).trim();

				RusticError topLevelError = new RusticError("error", topLevelMessage, detailMessage, src.getPathString(),
					lineNumberInclude.get(next) + 1, badLine);

				failures.put(next, topLevelError);

				continue;
			}

			ImmutableList<String> lines = read.lines();

			totalLines += lines.size();
			for (String line : lines) {
				totalChars += line.length();
			}

			if (totalLines > budget.maxTotalLines || totalChars > budget.maxTotalChars) {
				boolean linesTripped = totalLines > budget.maxTotalLines;
				String what = linesTripped ? "total lines" : "total characters";
				long actual = linesTripped ? totalLines : totalChars;
				long limit = linesTripped ? budget.maxTotalLines : budget.maxTotalChars;

				AbsolutePackPath src = cameFrom.get(next);

				if (src == null) {
					failures.put(next, budgetError(next, what, actual, limit, next.getPathString(), 1,
						lines.isEmpty() ? "" : lines.get(0)));
				} else {
					int includeLine = lineNumberInclude.get(next);
					failures.put(next, budgetError(next, what, actual, limit, src.getPathString(),
						includeLine + 1, nodes.get(src).getLines().get(includeLine).trim()));
				}

				budgetBreached = true;
				break;
			}

			FileNode node = new FileNode(next, lines);
			boolean selfInclude = false;

			for (Map.Entry<Integer, AbsolutePackPath> include : node.getIncludes().entrySet()) {
				int line = include.getKey();
				AbsolutePackPath included = include.getValue();

				includeResolutions++;

				if (includeResolutions > budget.maxIncludeResolutions) {
					failures.put(next, budgetError(next, "#include resolutions", includeResolutions,
						budget.maxIncludeResolutions, next.getPathString(), line + 1, lines.get(line)));
					budgetBreached = true;
					break;
				}

				if (next.equals(included)) {
					selfInclude = true;
					failures.put(next, new RusticError("error", "trivial #include cycle detected",
						"file includes itself", next.getPathString(), line + 1, lines.get(line)));

					break;
				} else if (!seen.contains(included)) {
					if (seen.size() >= budget.maxFiles) {
						failures.put(next, budgetError(next, "file count", seen.size() + 1L, budget.maxFiles,
							next.getPathString(), line + 1, lines.get(line)));
						budgetBreached = true;
						break;
					}

					queue.add(included);
					seen.add(included);
					reads.put(included, readLater(root, included));
					cameFrom.put(included, next);
					lineNumberInclude.put(included, line);
				}
			}

			if (budgetBreached) {
				break;
			}

			if (!selfInclude) {
				nodes.put(next, node);
			}
		}

		this.nodes = ImmutableMap.copyOf(nodes);
		this.failures = ImmutableMap.copyOf(failures);

		// On a budget breach the load is already failing through failures, and the graph is partial;
		// cycle detection over it could mask the breach with its own exception, so it only runs on a
		// fully walked graph.
		if (!budgetBreached) {
			detectCycle();
		}
	}

	/**
	 * Builds the failure recorded for a load budget breach and logs it loudly: the log line and the
	 * error both name the budget, the value it stopped at, and the limit, so an over-budget pack is
	 * refused with the reason visible instead of expanding until the process runs out of memory.
	 */
	private static RusticError budgetError(AbsolutePackPath file, String what, long actual, long limit,
										   String errorFile, int errorLine, String badLine) {
		String message = "shader pack load budget exceeded: " + what + " reached " + actual
			+ ", limit is " + limit;

		ShaderLogger.LOGGER.error("Refusing to load shader pack: {} (file {})", message, file.getPathString());

		return new RusticError("error", message,
			"pack exceeds the loader's total-work budget (#429 section 8-5); loading stops here",
			errorFile, errorLine, badLine);
	}

	private void detectCycle() {
		List<AbsolutePackPath> cycle = new ArrayList<>();
		Set<AbsolutePackPath> visited = new HashSet<>();
		Set<AbsolutePackPath> completed = new HashSet<>();

		for (AbsolutePackPath start : nodes.keySet()) {
			if (completed.contains(start)) {
				continue;
			}

			if (exploreForCycles(start, cycle, visited, completed)) {
				AbsolutePackPath lastFilePath = null;

				StringBuilder error = new StringBuilder();

				for (AbsolutePackPath node : cycle) {
					if (lastFilePath == null) {
						lastFilePath = node;
						continue;
					}

					FileNode lastFile = nodes.get(lastFilePath);
					int lineNumber = -1;

					for (Map.Entry<Integer, AbsolutePackPath> include : lastFile.getIncludes().entrySet()) {
						if (include.getValue().equals(node)) {
							lineNumber = include.getKey() + 1;
						}
					}

					// The chain comes from the DFS stack, so consecutive entries are real
					// #include edges and the lookup above always lands. The guard only keeps
					// a future mismatch from turning the cycle report itself into a crash.
					String badLine = lineNumber >= 1 && lineNumber <= lastFile.getLines().size()
						? lastFile.getLines().get(lineNumber - 1) : "";

					String detailMessage = node.equals(start) ? "final #include in cycle" : "#include involved in cycle";

					if (lastFilePath.equals(start)) {
						// first node in cycle
						error.append(new RusticError("error", "#include cycle detected",
							detailMessage, lastFilePath.getPathString(), lineNumber, badLine));
					} else {
						error.append("\n  = ").append(new RusticError("note", "cycle involves another file",
							detailMessage, lastFilePath.getPathString(), lineNumber, badLine));
					}

					lastFilePath = node;
				}

				error.append(
					"\n  = note: #include directives are resolved before any other preprocessor directives, any form of #include guard will not work" +
						"\n  = note: other cycles may still exist, only the first detected non-trivial cycle will be reported");

				// TODO: Expose this to the caller (more semantic error handling)
				ShaderLogger.LOGGER.error(error.toString());

				throw new IllegalStateException("Cycle detected in #include graph, see previous messages for details");
			}
		}
	}

	/**
	 * Three-colour DFS. {@code visiting} is the grey set (nodes on the current stack);
	 * {@code completed} is the black set (nodes whose subtree is proven acyclic). A black
	 * node is never re-entered, so a DAG-shaped include graph costs O(V + E) instead of
	 * re-exploring shared subgraphs exponentially.
	 */
	private boolean exploreForCycles(AbsolutePackPath frontier, List<AbsolutePackPath> path,
									 Set<AbsolutePackPath> visiting, Set<AbsolutePackPath> completed) {
		if (completed.contains(frontier)) {
			return false;
		}

		if (visiting.contains(frontier)) {
			path.add(frontier);
			return true;
		}

		path.add(frontier);
		visiting.add(frontier);

		for (AbsolutePackPath included : nodes.get(frontier).getIncludes().values()) {
			if (!nodes.containsKey(included)) {
				// file that failed to load for another reason, error should already be reported
				continue;
			}

			if (exploreForCycles(included, path, visiting, completed)) {
				return true;
			}
		}

		path.remove(path.size() - 1);
		visiting.remove(frontier);
		completed.add(frontier);

		return false;
	}

	public ImmutableMap<AbsolutePackPath, FileNode> getNodes() {
		return nodes;
	}

	public List<IncludeGraph> computeWeaklyConnectedComponents() {

		// TODO: WCC

		// TODO: This digraph might not be weakly connected
		//       A digraph is weakly connected if its corresponding undirected
		//       graph is connected
		//       Make an adjacency list and then go from there
		return Collections.singletonList(this);
	}

	public IncludeGraph map(Function<AbsolutePackPath, LineTransform> transformProvider) {
		ImmutableMap.Builder<AbsolutePackPath, FileNode> mappedNodes = ImmutableMap.builder();

		nodes.forEach((path, node) -> mappedNodes.put(path, node.map(transformProvider.apply(path))));

		return new IncludeGraph(mappedNodes.build(), failures);
	}

	public ImmutableMap<AbsolutePackPath, RusticError> getFailures() {
		return failures;
	}

	private record ReadResult(ImmutableList<String> lines, IOException failure) {}

	/**
	 * Queues a file read on the worker pool. Reading every file a pack references is pure I/O, and the graph is
	 * built from the main thread, so the reads overlap instead of blocking one by one.
	 *
	 * <p>A caller that already runs on a worker reads inline: the pool is bounded, and blocking a worker on a
	 * future queued behind the other workers would starve the pool when every worker builds a graph.
	 */
	private static CompletableFuture<ReadResult> readLater(Path root, AbsolutePackPath path) {
		if ((Thread.currentThread() instanceof ForkJoinWorkerThread)) {
			return CompletableFuture.completedFuture(read(root, path));
		}

		return CompletableFuture.supplyAsync(() -> read(root, path));
	}

	private static ReadResult read(Path root, AbsolutePackPath path) {
		try {
			return new ReadResult(ImmutableList.copyOf(readFile(path.resolved(root)).split("\\R")), null);
		} catch (IOException e) {
			return new ReadResult(null, e);
		}
	}

	private static String readFile(Path path) throws IOException {
		String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
		// A UTF-8 byte order mark (Windows editors write one) decodes to U+FEFF, which is not
		// whitespace: it stayed in front of the first line, so a first-line #include never
		// started with "#include" and a first-line #define was not recognised.
		if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
			text = text.substring(1);
		}
		return text;
	}
}
