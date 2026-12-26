package org.soutalab.facet.shader.shaderpack.option;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.soutalab.facet.shader.ShaderLogger;

import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class OptionSet {
	private final ImmutableMap<String, MergedBooleanOption> booleanOptions;
	private final ImmutableMap<String, MergedStringOption> stringOptions;
	private final ImmutableSet<String> ambiguousBooleanOptions;
	private final ImmutableSet<String> ambiguousStringOptions;

	private OptionSet(Builder builder) {
		this.booleanOptions = ImmutableMap.copyOf(builder.booleanOptions);
		this.stringOptions = ImmutableMap.copyOf(builder.stringOptions);
		this.ambiguousBooleanOptions = ImmutableSet.copyOf(builder.ambiguousBooleanOptions);
		this.ambiguousStringOptions = ImmutableSet.copyOf(builder.ambiguousStringOptions);
	}

	public ImmutableMap<String, MergedBooleanOption> getBooleanOptions() {
		return this.booleanOptions;
	}

	public ImmutableMap<String, MergedStringOption> getStringOptions() {
		return this.stringOptions;
	}

	public boolean isBooleanOption(String name) {
		// ImmutableMap.containsKey(null) dies with an unnamed NPE inside
		// Guava; refuse the null lookup key by name at this frozen table.
		Objects.requireNonNull(name, "name");
		return booleanOptions.containsKey(name);
	}

	public static Builder builder() {
		return new Builder();
	}

	public static class Builder {
		private final Map<String, MergedBooleanOption> booleanOptions;
		private final Map<String, MergedStringOption> stringOptions;
		// Names whose definitions conflicted. Without this tombstone a third
		// definition would find no existing entry and resurrect the option
		// with its own default, so whether an ambiguous option appears would
		// depend on definition count and order.
		private final Set<String> ambiguousBooleanOptions;
		private final Set<String> ambiguousStringOptions;

		public Builder() {
			// Linked, not hashed: OptionMenuContainer fills its unused-option pool from
			// these maps' key sets into a LinkedHashSet so the "*" dump keeps insertion
			// order, but a HashMap here scrambled that order into hash-bucket order
			// before the pool ever saw it. ImmutableMap.copyOf preserves the source
			// iteration order, so the built set now answers in first-defined order;
			// re-putting a merged duplicate keeps its first position, as before.
			this.booleanOptions = new LinkedHashMap<>();
			this.stringOptions = new LinkedHashMap<>();
			this.ambiguousBooleanOptions = new HashSet<>();
			this.ambiguousStringOptions = new HashSet<>();
		}

		public void addAll(OptionSet other) {
			Objects.requireNonNull(other, "other");
			// Ambiguity recorded in the other set still applies here: a name
			// that conflicted there must not survive from this builder either.
			for (String name : other.ambiguousBooleanOptions) {
				this.ambiguousBooleanOptions.add(name);
				this.booleanOptions.remove(name);
			}
			for (String name : other.ambiguousStringOptions) {
				this.ambiguousStringOptions.add(name);
				this.stringOptions.remove(name);
			}

			if (this.booleanOptions.isEmpty()) {
				other.booleanOptions.forEach((name, option) -> {
					if (!this.ambiguousBooleanOptions.contains(name)) {
						this.booleanOptions.put(name, option);
					}
				});
			} else {
				other.booleanOptions.values().forEach(this::addBooleanOption);
			}

			if (this.stringOptions.isEmpty()) {
				other.stringOptions.forEach((name, option) -> {
					if (!this.ambiguousStringOptions.contains(name)) {
						this.stringOptions.put(name, option);
					}
				});
			} else {
				other.stringOptions.values().forEach(this::addStringOption);
			}
		}

		public void addBooleanOption(OptionLocation location, BooleanOption option) {
			Objects.requireNonNull(location, "location");
			Objects.requireNonNull(option, "option");
			addBooleanOption(new MergedBooleanOption(location, option));
		}

		public void addBooleanOption(MergedBooleanOption proposed) {
			Objects.requireNonNull(proposed, "proposed");
			BooleanOption option = Objects.requireNonNull(proposed.getOption(), "proposed.option");

			if (ambiguousBooleanOptions.contains(option.getName())) {
				return;
			}

			MergedBooleanOption existing = booleanOptions.get(option.getName());

			MergedBooleanOption merged;

			if (existing != null) {
				merged = existing.merge(proposed);

				if (merged == null) {
					// TODO: Warn about ambiguous options better
					ShaderLogger.LOGGER.warn("Ignoring ambiguous boolean option " + option.getName());
					booleanOptions.remove(option.getName());
					ambiguousBooleanOptions.add(option.getName());
					return;
				}
			} else {
				merged = proposed;
			}

			booleanOptions.put(option.getName(), merged);
		}

		public void addStringOption(OptionLocation location, StringOption option) {
			Objects.requireNonNull(location, "location");
			Objects.requireNonNull(option, "option");
			addStringOption(new MergedStringOption(location, option));
		}

		public void addStringOption(MergedStringOption proposed) {
			Objects.requireNonNull(proposed, "proposed");
			StringOption option = Objects.requireNonNull(proposed.getOption(), "proposed.option");

			if (ambiguousStringOptions.contains(option.getName())) {
				return;
			}

			MergedStringOption existing = stringOptions.get(option.getName());

			MergedStringOption merged;

			if (existing != null) {
				merged = existing.merge(proposed);

				if (merged == null) {
					// TODO: Warn about ambiguous options better
					ShaderLogger.LOGGER.warn("Ignoring ambiguous string option " + option.getName());
					stringOptions.remove(option.getName());
					ambiguousStringOptions.add(option.getName());
					return;
				}
			} else {
				merged = proposed;
			}

			stringOptions.put(option.getName(), merged);
		}

		public OptionSet build() {
			// One name defined as a boolean in one file and a string in another is a conflict
			// between the types, which the per-type merge cannot see: both survived, the menu
			// showed the boolean, and the string's define, macros and profile values still acted on
			// the string. Treat it like any other ambiguous option and drop both.
			Set<String> booleanNames = new HashSet<>(booleanOptions.keySet());
			booleanNames.addAll(ambiguousBooleanOptions);
			Set<String> stringNames = new HashSet<>(stringOptions.keySet());
			stringNames.addAll(ambiguousStringOptions);
			booleanNames.retainAll(stringNames);
			for (String name : booleanNames) {
				ShaderLogger.LOGGER.warn("Ignoring option " + name + ": it is defined as both a boolean and a string option");
				booleanOptions.remove(name);
				stringOptions.remove(name);
				ambiguousBooleanOptions.add(name);
				ambiguousStringOptions.add(name);
			}
			return new OptionSet(this);
		}
	}
}
