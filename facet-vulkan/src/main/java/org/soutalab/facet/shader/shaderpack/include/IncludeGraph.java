package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.concurrent.ForkJoinWorkerThread;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.error.RusticError;
import org.soutalab.facet.shader.shaderpack.transform.line.LineTransform;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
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
	 *
	 * <p>The line and character budgets are enforced while reading, not after: each file is stream-decoded
	 * and counted against the shared totals chunk by chunk, aborting as soon as a total passes its budget,
	 * and at most {@link #MAX_IN_FLIGHT_READS} reads run at once. Accounting only finished reads would let
	 * one decompression-bomb source (or many large files read in parallel) allocate its whole expanded
	 * text before any check ran, which is the input this budget exists to refuse. One consequence: line
	 * breaks are also counted as they stream, with one trailing break per file allowed past the line
	 * budget, so a file padded with more trailing blank lines than the whole line budget is refused
	 * instead of being read to the end to discover they would have been discarded.
	 */
	static final class LoadBudget {
		static final int MAX_FILES = 8192;
		static final long MAX_TOTAL_LINES = 4_000_000L;
		static final long MAX_TOTAL_CHARS = 268_435_456L;
		static final long MAX_INCLUDE_RESOLUTIONS = 1_000_000L;
		static final int MAX_IN_FLIGHT_READS = 8;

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
	private final ImmutableList<AbsolutePackPath> startingPaths;

	private IncludeGraph(ImmutableMap<AbsolutePackPath, FileNode> nodes,
						 ImmutableMap<AbsolutePackPath, RusticError> failures,
						 ImmutableList<AbsolutePackPath> startingPaths) {
		this.nodes = nodes;
		this.failures = failures;
		this.startingPaths = startingPaths;
	}

	public IncludeGraph(Path root, ImmutableList<AbsolutePackPath> startingPaths) {
		this(root, startingPaths, LoadBudget.DEFAULT);
	}

	IncludeGraph(Path root, ImmutableList<AbsolutePackPath> requestedPaths, LoadBudget budget) {
		// A dimension folder that normalises to the pack base lists the base sources twice. Each file
		// is read once, so a repeated start would join a read that is already gone.
		ImmutableList<AbsolutePackPath> startingPaths = ImmutableSet.copyOf(requestedPaths).asList();
		Map<AbsolutePackPath, AbsolutePackPath> cameFrom = new HashMap<>();
		Map<AbsolutePackPath, Integer> lineNumberInclude = new HashMap<>();

		// LinkedHashMap, not HashMap: getNodes()/getFailures() iteration
		// order is observable - ShaderPackOptions merges each file's
		// option set in getNodes() order and ShaderPack reports load
		// failures in getFailures() order - so both tables are assembled
		// in discovery order below instead of hash-bucket order.
		Map<AbsolutePackPath, FileNode> nodes = new LinkedHashMap<>();
		Map<AbsolutePackPath, RusticError> failures = new LinkedHashMap<>();

		List<AbsolutePackPath> queue = new ArrayList<>(startingPaths);
		Set<AbsolutePackPath> seen = new LinkedHashSet<>(startingPaths);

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

		// Shared by every read in this load: the streaming counters the readers abort against, and the
		// in-flight bound. Each distinct file is submitted once, so its characters are counted once.
		ReadBudget readBudget = new ReadBudget(budget);
		Semaphore inFlight = new Semaphore(LoadBudget.MAX_IN_FLIGHT_READS);

		Map<AbsolutePackPath, CompletableFuture<ReadResult>> reads = new HashMap<>();
		if (!budgetBreached) {
			for (AbsolutePackPath start : startingPaths) {
				if (!reads.containsKey(start)) {
					reads.put(start, readLater(root, start, readBudget, inFlight));
				}
			}
		}

		while (!queue.isEmpty() && !budgetBreached) {
			AbsolutePackPath next = queue.remove(queue.size() - 1);

			final ReadResult read = reads.remove(next).join();

			if (read.breach() != null) {
				// The streaming reader aborted past a budget; the file was never materialised whole,
				// so there is no bad line to quote from it.
				BudgetBreach breach = read.breach();
				AbsolutePackPath src = cameFrom.get(next);

				if (src == null) {
					failures.put(next, budgetError(next, breach.what(), breach.actual(), breach.limit(),
						next.getPathString(), 1, ""));
				} else {
					int includeLine = lineNumberInclude.get(next);
					failures.put(next, budgetError(next, breach.what(), breach.actual(), breach.limit(),
						src.getPathString(), includeLine + 1,
						nodes.get(src).getLines().get(includeLine).trim()));
				}

				budgetBreached = true;
				break;
			}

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
					reads.put(included, readLater(root, included, readBudget, inFlight));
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

		// The walk is done joining reads; any still queued or running belong to a breached load and
		// should stop at their next chunk instead of reading on in the background.
		readBudget.stop();

		this.nodes = ImmutableMap.copyOf(inDiscoveryOrder(nodes, seen));
		this.failures = ImmutableMap.copyOf(inDiscoveryOrder(failures, seen));
		this.startingPaths = startingPaths;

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

	/**
	 * {@code table} reordered to discovery order: the seeded starting
	 * paths in the order they were given, then each included file in
	 * the order the walk first discovered it (include line order within
	 * a file). Entries the walk never discovered - a budget refusal
	 * naming the file past the cap - keep their insertion order at the
	 * end. Contents are unchanged; only iteration order is pinned.
	 */
	private static <V> Map<AbsolutePackPath, V> inDiscoveryOrder(
			Map<AbsolutePackPath, V> table, Set<AbsolutePackPath> discoveryOrder) {
		Map<AbsolutePackPath, V> ordered = new LinkedHashMap<>();
		for (AbsolutePackPath path : discoveryOrder) {
			V value = table.get(path);
			if (value != null) {
				ordered.put(path, value);
			}
		}
		ordered.putAll(table);
		return ordered;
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
	 * Three-colour DFS, iterative: {@code visiting} is the grey set (nodes on the current stack);
	 * {@code completed} is the black set (nodes whose subtree is proven acyclic). A black
	 * node is never re-entered, so a DAG-shaped include graph costs O(V + E) instead of
	 * re-exploring shared subgraphs exponentially. The explicit stack keeps a deep-but-valid
	 * include chain (bounded by the load file budget) from overflowing the call stack, and
	 * visits edges in the same order the recursive form did, so {@code path} holds the same
	 * chain when a cycle is found.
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

		List<AbsolutePackPath> stack = new ArrayList<>();
		List<java.util.Iterator<AbsolutePackPath>> edges = new ArrayList<>();
		path.add(frontier);
		visiting.add(frontier);
		stack.add(frontier);
		edges.add(nodes.get(frontier).getIncludes().values().iterator());

		while (!stack.isEmpty()) {
			java.util.Iterator<AbsolutePackPath> edge = edges.get(edges.size() - 1);
			if (!edge.hasNext()) {
				AbsolutePackPath done = stack.remove(stack.size() - 1);
				edges.remove(edges.size() - 1);
				path.remove(path.size() - 1);
				visiting.remove(done);
				completed.add(done);
				continue;
			}
			AbsolutePackPath included = edge.next();
			if (!nodes.containsKey(included) || completed.contains(included)) {
				// file that failed to load for another reason, error should already be reported
				continue;
			}
			if (visiting.contains(included)) {
				path.add(included);
				return true;
			}
			path.add(included);
			visiting.add(included);
			stack.add(included);
			edges.add(nodes.get(included).getIncludes().values().iterator());
		}
		return false;
	}

	public ImmutableMap<AbsolutePackPath, FileNode> getNodes() {
		return nodes;
	}

	/**
	 * The program paths the walk was seeded with. Each one heads a "logical
	 * file" - itself plus everything reachable through its #include edges -
	 * which is the scope {@code OptionAnnotatedSource.getOptionSet}'s boolean
	 * define confirmation is documented to use.
	 */
	public ImmutableList<AbsolutePackPath> getStartingPaths() {
		return startingPaths;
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

		return new IncludeGraph(mappedNodes.build(), failures, startingPaths);
	}

	public ImmutableMap<AbsolutePackPath, RusticError> getFailures() {
		return failures;
	}

	private record BudgetBreach(String what, long actual, long limit) {}

	private record ReadResult(ImmutableList<String> lines, IOException failure, BudgetBreach breach) {}

	/** Carries a budget breach out of the streaming reader to {@link #read}. */
	private static final class BudgetExceeded extends RuntimeException {
		final BudgetBreach breach;

		BudgetExceeded(BudgetBreach breach) {
			super(breach.what());
			this.breach = breach;
		}
	}

	/**
	 * The streaming side of the load budget, shared by every read in one load. Readers add each chunk's
	 * characters, line breaks and confirmed lines to these totals before materialising the chunk, and
	 * abort the moment a total passes its budget, so the text held across all in-flight and finished
	 * reads stays within the budget (plus one chunk per in-flight read) instead of growing to the
	 * pack's full expanded size first. The first breach is remembered so sibling reads stop at their
	 * next chunk and report the same named refusal rather than reading on.
	 */
	private static final class ReadBudget {
		private final LoadBudget budget;
		private final long maxBreaks;
		private final AtomicLong chars = new AtomicLong();
		private final AtomicLong lines = new AtomicLong();
		private final AtomicLong breaks = new AtomicLong();
		private final AtomicReference<BudgetBreach> breach = new AtomicReference<>();
		private volatile boolean stopped;

		ReadBudget(LoadBudget budget) {
			this.budget = budget;
			// A file within the line budget has at most one more break than lines (its final
			// newline), so breaks past the line budget plus one per budgeted file mean either
			// too many lines or trailing blank lines beyond the whole line budget.
			this.maxBreaks = budget.maxTotalLines > Long.MAX_VALUE - budget.maxFiles
				? Long.MAX_VALUE
				: budget.maxTotalLines + budget.maxFiles;
		}

		/** Throws if this load has already breached or the walk has stopped joining reads. */
		void checkLive() {
			BudgetBreach existing = breach.get();
			if (existing != null) {
				throw new BudgetExceeded(existing);
			}
			if (stopped) {
				throw new BudgetExceeded(new BudgetBreach("total characters", chars.get(),
					budget.maxTotalChars));
			}
		}

		void addChars(long count) {
			long total = chars.addAndGet(count);
			if (total > budget.maxTotalChars) {
				throw fail(new BudgetBreach("total characters", total, budget.maxTotalChars));
			}
		}

		void addBreaks(long count) {
			long total = breaks.addAndGet(count);
			if (total > maxBreaks) {
				throw fail(new BudgetBreach("total lines", total - budget.maxFiles,
					budget.maxTotalLines));
			}
		}

		void addLines(long count) {
			long total = lines.addAndGet(count);
			if (total > budget.maxTotalLines) {
				throw fail(new BudgetBreach("total lines", total, budget.maxTotalLines));
			}
		}

		private BudgetExceeded fail(BudgetBreach newBreach) {
			breach.compareAndSet(null, newBreach);
			return new BudgetExceeded(breach.get());
		}

		void stop() {
			stopped = true;
		}
	}

	/**
	 * Queues a file read on the worker pool. Reading every file a pack references is pure I/O, and the graph is
	 * built from the main thread, so the reads overlap instead of blocking one by one. At most
	 * {@link LoadBudget#MAX_IN_FLIGHT_READS} reads run at once; the rest wait, so a pack with hundreds of
	 * starting programs cannot put hundreds of expanding files in flight ahead of the budget.
	 *
	 * <p>A caller that already runs on a worker reads inline: the pool is bounded, and blocking a worker on a
	 * future queued behind the other workers would starve the pool when every worker builds a graph. Inline
	 * reads need no in-flight permit because the constructing thread runs them one at a time.
	 */
	private static CompletableFuture<ReadResult> readLater(Path root, AbsolutePackPath path,
														   ReadBudget readBudget, Semaphore inFlight) {
		if ((Thread.currentThread() instanceof ForkJoinWorkerThread)) {
			return CompletableFuture.completedFuture(read(root, path, readBudget));
		}

		return CompletableFuture.supplyAsync(() -> {
			try {
				inFlight.acquire();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return new ReadResult(null, new IOException("interrupted waiting to read shader source"), null);
			}
			try {
				return read(root, path, readBudget);
			} finally {
				inFlight.release();
			}
		});
	}

	private static ReadResult read(Path root, AbsolutePackPath path, ReadBudget readBudget) {
		try {
			readBudget.checkLive();
			try (InputStream in = Files.newInputStream(path.resolved(root));
				 Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
				return new ReadResult(readLines(reader, readBudget), null, null);
			}
		} catch (BudgetExceeded e) {
			return new ReadResult(null, null, e.breach);
		} catch (IOException e) {
			return new ReadResult(null, e, null);
		}
	}

	/** The line-break characters of the {@code \R} the whole-file read used to split on. */
	private static boolean isLineBreak(char c) {
		return c == '\n' || c == '\r' || c == '\u000B' || c == '\f'
			|| c == '\u0085' || c == '\u2028' || c == '\u2029';
	}

	/**
	 * Stream-decodes one source file into lines, counting against the shared budget as it goes. The
	 * result matches splitting the whole decoded text on {@code \R}: break characters are dropped,
	 * {@code \r\n} is one break, trailing empty lines are discarded, and an empty file is one empty
	 * line. Empty lines are only materialised once a later non-empty line confirms they are not
	 * trailing, so a file of nothing but line breaks is counted, not stored, until the line budget
	 * refuses it.
	 */
	private static ImmutableList<String> readLines(Reader reader, ReadBudget readBudget) throws IOException {
		List<String> lines = new ArrayList<>();
		StringBuilder current = new StringBuilder();
		long pendingEmptyLines = 0;
		boolean currentCounted = false;
		boolean firstChar = true;
		boolean afterCarriageReturn = false;
		boolean sawAnyChar = false;

		char[] chunk = new char[8192];
		int read;
		while ((read = reader.read(chunk)) != -1) {
			readBudget.checkLive();

			// Count the chunk before materialising any of it, so an over-budget chunk is refused
			// without first growing the line storage by its size.
			long chunkChars = 0;
			long chunkBreaks = 0;
			boolean scanFirst = firstChar;
			boolean scanAfterCr = afterCarriageReturn;
			for (int i = 0; i < read; i++) {
				char c = chunk[i];
				if (scanFirst) {
					scanFirst = false;
					// A UTF-8 byte order mark (Windows editors write one) decodes to U+FEFF, which
					// is not whitespace: it stayed in front of the first line, so a first-line
					// #include never started with "#include" and a first-line #define was not
					// recognised. It is neither stored nor counted.
					if (c == '\uFEFF') {
						continue;
					}
				}
				if (scanAfterCr && c == '\n') {
					scanAfterCr = false;
					continue;
				}
				scanAfterCr = c == '\r';
				if (isLineBreak(c)) {
					chunkBreaks++;
				} else {
					chunkChars++;
				}
			}
			readBudget.addChars(chunkChars);
			readBudget.addBreaks(chunkBreaks);

			for (int i = 0; i < read; i++) {
				char c = chunk[i];
				if (firstChar) {
					firstChar = false;
					if (c == '\uFEFF') {
						continue;
					}
				}
				sawAnyChar = true;
				if (afterCarriageReturn && c == '\n') {
					afterCarriageReturn = false;
					continue;
				}
				afterCarriageReturn = c == '\r';

				if (isLineBreak(c)) {
					if (current.length() > 0) {
						lines.add(current.toString());
						current.setLength(0);
					} else {
						pendingEmptyLines++;
					}
					currentCounted = false;
				} else {
					if (!currentCounted) {
						// This line and every empty line before it are confirmed lines now;
						// count them before materialising the empty ones.
						readBudget.addLines(pendingEmptyLines + 1);
						for (long empty = 0; empty < pendingEmptyLines; empty++) {
							lines.add("");
						}
						pendingEmptyLines = 0;
						currentCounted = true;
					}
					current.append(c);
				}
			}
		}

		if (current.length() > 0) {
			lines.add(current.toString());
		} else if (!sawAnyChar) {
			readBudget.addLines(1);
			lines.add("");
		}
		return ImmutableList.copyOf(lines);
	}
}
