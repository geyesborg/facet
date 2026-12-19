package org.soutalab.facet.shader.shaderpack.option;

import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

public class ProfileSet {
	// Include chains deeper than this are skipped per-profile instead of
	// recursing until StackOverflowError escapes fromTree. Real packs nest a
	// handful of levels; 256 is far above that and far below stack limits.
	private static final int MAX_INCLUDE_DEPTH = 256;
	private final LinkedHashMap<String, Profile> orderedProfiles; // The order that profiles should cycle through
	private final List<Profile> sortedProfiles; // The order that profiles should be scanned through

	public ProfileSet(LinkedHashMap<String, Profile> orderedProfiles) {
		List<Profile> sorted = new ArrayList<>(orderedProfiles.values());

		Comparator<Profile> lowToHigh = Comparator.comparing(p -> p.precedence);
		Comparator<Profile> highToLow = lowToHigh.reversed();

		// Compare profiles with many constraints (high precedence) first before comparing ones with
		// few constraints, needed for accurate matching when one profile contains an additional constraint
		// to another profile but is otherwise the same;
		sorted.sort(highToLow);

		if (ShaderLogger.ENABLE_DEBUG) {
			sorted.forEach(p -> System.out.println(p.name + ":" + p.precedence));
		}

		this.sortedProfiles = sorted;
		this.orderedProfiles = orderedProfiles;
	}

	public void forEach(BiConsumer<String, Profile> action) {
		orderedProfiles.forEach(action);
	}

	public ProfileResult scan(OptionSet options, OptionValues values) {
		if (sortedProfiles.size() <= 0) {
			return new ProfileResult(null, null, null);
		}

		for (int i = 0; i < sortedProfiles.size(); i++) {
			Profile current = sortedProfiles.get(i);

			if (current.matches(options, values)) {
				Profile next = sortedProfiles.get(Math.floorMod(i + 1, sortedProfiles.size()));
				Profile prev = sortedProfiles.get(Math.floorMod(i - 1, sortedProfiles.size()));

				return new ProfileResult(current, next, prev);
			}
		}

		// Default return if no profiles matched
		Profile next = sortedProfiles.get(0);
		Profile prev = sortedProfiles.get(sortedProfiles.size() - 1);

		return new ProfileResult(null, next, prev);
	}

	public static ProfileSet fromTree(Map<String, List<String>> tree, OptionSet optionSet) {
		LinkedHashMap<String, Profile> profiles = new LinkedHashMap<>();
		// Completed profiles are immutable and Builder.addAll copies out of
		// them, so one parse per name serves every include route. Without
		// this a diamond include graph re-parses exponentially (each level
		// includes the previous twice).
		Map<String, Profile> parsed = new LinkedHashMap<>();

		for (String name : tree.keySet()) {
			// One missing or cyclic include used to abort the whole pack, even when the
			// profile was never selected. Skip only the profile that cannot be built; a
			// profile that includes it fails the same way and is skipped too.
			try {
				profiles.put(name, parse(name, new ArrayList<>(), tree, optionSet, parsed));
			} catch (IllegalArgumentException e) {
				ShaderLogger.LOGGER.warn("Skipping profile \"" + name + "\": " + e.getMessage());
			}
		}

		return new ProfileSet(profiles);
	}

	private static Profile parse(String name, List<String> parents, Map<String, List<String>> tree, OptionSet optionSet, Map<String, Profile> parsed) throws IllegalArgumentException {
		Profile cached = parsed.get(name);
		if (cached != null) {
			return cached;
		}
		if (parents.size() >= MAX_INCLUDE_DEPTH) {
			throw new IllegalArgumentException("Profile \"" + name
					+ "\" is included more than " + MAX_INCLUDE_DEPTH + " levels deep");
		}
		Profile.Builder builder = new Profile.Builder(name);
		List<String> options = tree.get(name);

		if (options == null) {
			throw new IllegalArgumentException("Profile \"" + name + "\" does not exist!");
		}

		for (String option : options) {
			if (option.startsWith("!program.")) {
				builder.disableProgram(option.substring("!program.".length()));
			} else if (option.startsWith("profile.")) {
				String dependency = option.substring("profile.".length());

				if (parents.contains(dependency)) {
					throw new IllegalArgumentException("Error parsing profile \"" + name
							+ "\", recursively included by: " + String.join(", ", parents));
				}

				// parents is the include path to this profile, not every profile seen
				// so far: a dependency reached through two branches is not a cycle.
				parents.add(dependency);
				try {
					builder.addAll(parse(dependency, parents, tree, optionSet, parsed));
				} finally {
					parents.remove(parents.size() - 1);
				}
			} else if (option.startsWith("!")) {
				builder.option(option.substring(1), "false");
			} else if (option.contains("=")) {
				int splitPoint = option.indexOf("=");
				addValue(builder, optionSet, option.substring(0, splitPoint), option.substring(splitPoint + 1));
			} else if (option.contains(":")) {
				int splitPoint = option.indexOf(":");
				addValue(builder, optionSet, option.substring(0, splitPoint), option.substring(splitPoint + 1));
			} else if (optionSet.isBooleanOption(option)) {
				builder.option(option, "true");
			} else {
				ShaderLogger.LOGGER.warn("Invalid pack option: " + option);
			}
		}

		Profile profile = builder.build();
		parsed.put(name, profile);
		return profile;
	}

	/**
	 * Records an {@code name=value} / {@code name:value} profile entry. The bare and {@code !}
	 * forms store the canonical "true"/"false", but a boolean option written with an explicit
	 * value kept its raw token, so {@code SHADOWS=1} never matched (the matcher compares
	 * "true") and never applied (the value reads as invalid, so the default). A boolean option
	 * accepts the spellings the {@code shaders.properties} boolean directives do (true/1,
	 * false/0) and any other value is dropped with a warning instead of being stored.
	 */
	private static void addValue(Profile.Builder builder, OptionSet optionSet, String name, String value) {
		if (optionSet.isBooleanOption(name)) {
			if (value.equals("true") || value.equals("1")) {
				value = "true";
			} else if (value.equals("false") || value.equals("0")) {
				value = "false";
			} else {
				ShaderLogger.LOGGER.warn("Invalid value for boolean pack option " + name + " in a profile: got " + value
						+ ", but expected true, false, 1 or 0; ignoring it");
				return;
			}
		}
		builder.option(name, value);
	}

	/**
	 * Every option name any profile in this set constrains. Applying a profile
	 * from this set resets exactly these options, so the other profile
	 * selector's values and manual edits outside this set survive.
	 */
	public Set<String> constrainedOptionNames() {
		Set<String> names = new HashSet<>();
		for (Profile profile : orderedProfiles.values()) {
			names.addAll(profile.optionValues.keySet());
		}
		return names;
	}

	public int size() {
		return sortedProfiles.size();
	}

	public static class ProfileResult {
		public final Optional<Profile> current;
		public final Profile next;
		public final Profile previous;

		private ProfileResult(@Nullable Profile current, Profile next, Profile previous) {
			this.current = Optional.ofNullable(current);
			this.next = next;
			this.previous = previous;
		}
	}
}
