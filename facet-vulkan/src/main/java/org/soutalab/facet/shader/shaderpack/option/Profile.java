package org.soutalab.facet.shader.shaderpack.option;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class Profile {
	public final String name;
	public final int precedence; // Used for prioritizing during matching
	public final Map<String, String> optionValues;
	public final List<String> disabledPrograms;

	private Profile(String name, Map<String, String> optionValues, List<String> disabledPrograms, int precedence) {
		this.name = name;
		this.optionValues = optionValues;
		this.precedence = precedence;
		this.disabledPrograms = disabledPrograms;
	}

	public boolean matches(OptionSet options, OptionValues values) {
		// Refuse by name before the loop: with no option entries the
		// loop never dereferenced either argument, so a null option
		// set or values silently matched everything, while a profile
		// with entries died unnamed on the same call - whether a
		// missing table was an error depended on profile emptiness.
		Objects.requireNonNull(options,
				"Profile '" + name + "' needs an option set to match against");
		Objects.requireNonNull(values,
				"Profile '" + name + "' needs option values to match against");
		for (Map.Entry<String, String> entry : this.optionValues.entrySet()) {
			String option = entry.getKey();
			String value = entry.getValue();

			if (options.getBooleanOptions().containsKey(option)) {
				boolean currentValue = values.getBooleanValueOrDefault(option);

				if (!Boolean.toString(currentValue).equals(value)) {
					return false;
				}
			}
			if (options.getStringOptions().containsKey(option)) {
				String currentValue = values.getStringValueOrDefault(option);

				if (!value.equals(currentValue)) {
					return false;
				}
			}
		}

		return true;
	}

	public static class Builder {
		private final String name;
		// Linked, not hashed: applying a profile writes these values into the
		// runtime's LinkedHashMap of pending overrides in iteration order, so a
		// HashMap here scrambled the saved order into hash-bucket order instead
		// of the order the pack declared them (disabledPrograms below already
		// keeps declaration order the same way). ImmutableMap.copyOf preserves
		// the source iteration order; re-putting an overridden option keeps its
		// first position and takes the new value, as before.
		private final Map<String, String> optionValues = new LinkedHashMap<>();
		// A set, not a list: including the same profile through two routes (or
		// twice in one profile) must not duplicate its disabled programs, and a
		// diamond include graph would otherwise double this list per level.
		private final LinkedHashSet<String> disabledPrograms = new LinkedHashSet<>();

		public Builder(String name) {
			// Refuse a profile nothing can select by name before it
			// freezes in: the properties parser already refuses an
			// empty profile name, and ProfileSet.parse drops empty
			// option/program tokens the same way, but a directly built
			// profile (or a hand-built tree handed to fromTree) could
			// carry the empty forms unchecked as phantoms that inflate
			// precedence and match nothing. Nulls died unnamed in the
			// Immutable copy at build(). IllegalArgumentException, not
			// NullPointerException, so fromTree's per-profile catch
			// skips only the malformed profile instead of aborting the
			// pack. An empty option value is not refused: a pack may
			// declare it as an allowed spelling.
			if (name == null || name.isEmpty()) {
				throw new IllegalArgumentException("A profile needs a non-empty name");
			}
			this.name = name;
		}

		public Builder option(String optionId, String value) {
			if (optionId == null || optionId.isEmpty()) {
				throw new IllegalArgumentException(
						"A profile option needs a non-empty option id");
			}
			if (value == null) {
				throw new IllegalArgumentException(
						"A profile option needs a value for '" + optionId + "'");
			}
			this.optionValues.put(optionId, value);

			return this;
		}

		public Builder disableProgram(String programId) {
			if (programId == null || programId.isEmpty()) {
				throw new IllegalArgumentException(
						"A disabled program needs a non-empty program id");
			}
			this.disabledPrograms.add(programId);

			return this;
		}

		public Builder addAll(Profile other) {
			if (other == null) {
				throw new IllegalArgumentException(
						"A profile include needs a profile to include");
			}
			this.optionValues.putAll(other.optionValues);
			this.disabledPrograms.addAll(other.disabledPrograms);

			return this;
		}

		public Profile build() {
			return new Profile(name, ImmutableMap.copyOf(optionValues), ImmutableList.copyOf(disabledPrograms),
					optionValues.size());
		}

		/**
		 * Builds with precedence counting only the constraints {@link Profile#matches}
		 * actually checks. An entry naming an option the pack does not declare is
		 * stored as written, but matches() skips it, so counting it let a profile
		 * constraining only stale/renamed names match everything at an inflated
		 * precedence, outrank a real profile, and apply its disabled programs.
		 */
		public Profile build(OptionSet options) {
			// Same emptiness trap as matches(): an entry-less builder
			// never dereferenced a null option set and froze in at
			// precedence 0 as if the pack declared nothing, while a
			// builder with entries died unnamed.
			Objects.requireNonNull(options,
					"Profile '" + name + "' needs an option set to build against");
			int precedence = 0;
			for (String option : optionValues.keySet()) {
				if (options.getBooleanOptions().containsKey(option)
						|| options.getStringOptions().containsKey(option)) {
					precedence++;
				}
			}
			return new Profile(name, ImmutableMap.copyOf(optionValues), ImmutableList.copyOf(disabledPrograms),
					precedence);
		}
	}
}
