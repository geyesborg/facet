package org.soutalab.facet.shader.shaderpack.option;

import com.google.common.collect.ImmutableMap;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.FileNode;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A helper class that dispatches all the heavy lifting needed to discover, merge, and apply shader pack options to
 * an existing {@link IncludeGraph}.
 */
public class ShaderPackOptions {
	private final OptionSet optionSet;
	private final OptionValues optionValues;
	private final IncludeGraph includes;

	public ShaderPackOptions(IncludeGraph graph, Map<String, String> changedConfigs) {
		Map<AbsolutePackPath, OptionAnnotatedSource> allAnnotations = new HashMap<>();
		OptionSet.Builder setBuilder = OptionSet.builder();

		graph.computeWeaklyConnectedComponents().forEach(subgraph -> {
			ImmutableMap.Builder<AbsolutePackPath, OptionAnnotatedSource> annotationBuilder = ImmutableMap.builder();

			subgraph.getNodes().forEach((path, node) -> {
				annotationBuilder.put(path, new OptionAnnotatedSource(node.getLines()));
			});

			ImmutableMap<AbsolutePackPath, OptionAnnotatedSource> annotations = annotationBuilder.build();

			// The documented scope for confirming a boolean #define is the "logical
			// file": a program file plus everything reachable through its #include
			// edges. The pool used to be the whole weakly connected component -
			// which is still the entire graph, the WCC split being unimplemented -
			// so an #ifdef in a translation unit that never sees the define
			// confirmed it anyway, minting a menu option nothing reads. Confirm
			// per logical file: for each starting path, the names referenced in
			// its closure confirm the defines that closure contains.
			Map<AbsolutePackPath, Set<String>> referencesByRoot = new HashMap<>();
			Map<AbsolutePackPath, Set<AbsolutePackPath>> rootsCovering = new HashMap<>();
			for (AbsolutePackPath root : subgraph.getStartingPaths()) {
				Set<AbsolutePackPath> closure = closureOf(subgraph.getNodes(), root);
				if (closure == null) {
					// The starting path itself failed to load; its error is in failures.
					continue;
				}

				Set<String> referenced = new HashSet<>();
				for (AbsolutePackPath path : closure) {
					referenced.addAll(annotations.get(path).getBooleanDefineReferences().keySet());
					rootsCovering.computeIfAbsent(path, p -> new HashSet<>()).add(root);
				}
				referencesByRoot.put(root, referenced);
			}

			annotations.forEach((path, annotatedSource) -> {
				Set<String> confirmed = new HashSet<>();
				for (AbsolutePackPath root : rootsCovering.getOrDefault(path, Set.of())) {
					confirmed.addAll(referencesByRoot.get(root));
				}
				OptionSet set = annotatedSource.getOptionSet(path, Collections.unmodifiableSet(confirmed));
				setBuilder.addAll(set);
			});

			allAnnotations.putAll(annotations);
		});

		this.optionSet = setBuilder.build();
		this.optionValues = new MutableOptionValues(optionSet, changedConfigs);

		this.includes = graph.map(path -> allAnnotations.get(path).asTransform(optionValues));
	}

	/**
	 * Every file in {@code start}'s logical file: itself plus everything
	 * reachable through its #include edges. Null when {@code start} is not in
	 * the graph - a starting path whose own read failed is already reported in
	 * the graph's failures.
	 */
	private static Set<AbsolutePackPath> closureOf(Map<AbsolutePackPath, FileNode> nodes,
												   AbsolutePackPath start) {
		if (!nodes.containsKey(start)) {
			return null;
		}

		Set<AbsolutePackPath> closure = new HashSet<>();
		List<AbsolutePackPath> stack = new java.util.ArrayList<>();
		stack.add(start);

		while (!stack.isEmpty()) {
			AbsolutePackPath next = stack.remove(stack.size() - 1);
			FileNode node = nodes.get(next);
			if (node == null) {
				// An include target that failed to load; its error is in failures.
				continue;
			}
			if (!closure.add(next)) {
				continue;
			}
			stack.addAll(node.getIncludes().values());
		}

		return closure;
	}

	public OptionSet getOptionSet() {
		return optionSet;
	}

	public OptionValues getOptionValues() {
		return optionValues;
	}

	public IncludeGraph getIncludes() {
		return includes;
	}
}
