package org.soutalab.facet.shader.shaderpack.option.menu;

import com.google.common.collect.Lists;
import lombok.Getter;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.ShaderProperties;
import org.soutalab.facet.shader.shaderpack.option.ProfileSet;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class OptionMenuContainer {
	public final OptionMenuElementScreen mainScreen;
	// Declaration order, matching getSubScreenOptions(): the dangling-link scan
	// below walks subScreens.values(), so a HashMap here scrambled the
	// first-seen order danglingLinkTargets promises.
	public final Map<String, OptionMenuElementScreen> subScreens = new LinkedHashMap<>();
	/** Link targets with no declared sub-screen, in first-seen order; warned once each below. */
	public final List<String> danglingLinkTargets = new ArrayList<>();

	private final List<OptionMenuOptionElement> usedOptionElements = new ArrayList<>();
	// Sets, not lists: every option a screen places pays a contains+remove pair,
	// and on lists that is a linear scan per option - quadratic construction for
	// a pack like BSL with hundreds of options. LinkedHashSet keeps the dump's
	// insertion order identical to the old list order.
	private final Set<String> usedOptions = new LinkedHashSet<>();
	private final Set<String> unusedOptions = new LinkedHashSet<>(); // To be used when screens contain a "*" element
	// Screens with a "*" element queue their backing list and insertion index.
	// Identity-ordered, not a HashMap keyed by the mutable list: equal-content
	// screens collapsed onto one entry, consuming an entry mutated its key,
	// and hash order made the dump order nondeterministic.
	private final List<UnusedOptionDump> unusedOptionDumpQueue = new ArrayList<>();

	private record UnusedOptionDump(List<OptionMenuElement> elements, int index) {}

	@Getter private final ProfileSet profiles;
    @Getter private final ProfileSet profiles2;

	public OptionMenuContainer(ShaderProperties shaderProperties, ShaderPackOptions shaderPackOptions, ProfileSet profiles) {
		// The pack only ever hands over its real properties and options
		// with the profile set ProfileSet.fromTree built, and the screens
		// below dereference all three (profiles through the element
		// factory's size check). A null profiles used to freeze here and
		// only die unnamed on the first <profile> element; refuse each
		// null by name instead.
		Objects.requireNonNull(shaderProperties, "shaderProperties");
		Objects.requireNonNull(shaderPackOptions, "shaderPackOptions");
		this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.profiles2 = ProfileSet.fromTree(shaderProperties.getProfiles2(), shaderPackOptions.getOptionSet());

		// The pool of unused options is filled before any screen is built, so an option a screen
		// shows is removed from it; filled afterwards, it put the main screen's options back.
		this.unusedOptions.addAll(shaderPackOptions.getOptionSet().getBooleanOptions().keySet());
		this.unusedOptions.addAll(shaderPackOptions.getOptionSet().getStringOptions().keySet());

		// note: if the Shader Pack does not provide a list of options for the main screen, then dump all options on to
		// the main screen by default.
		this.mainScreen = new OptionMenuMainElementScreen(
			this, shaderProperties, shaderPackOptions,
			shaderProperties.getMainScreenOptions().orElseGet(() -> Collections.singletonList("*")),
			shaderProperties.getMainScreenColumnCount());

		Map<String, Integer> subScreenColumnCounts = shaderProperties.getSubScreenColumnCount();
		shaderProperties.getSubScreenOptions().forEach((screenKey, options) -> {
			subScreens.put(screenKey, new OptionMenuSubElementScreen(
					screenKey, this, shaderProperties, shaderPackOptions, options, Optional.ofNullable(subScreenColumnCounts.get(screenKey))));
		});

		// Dump all unused options into screens containing "*". Every queued
		// screen gets the same snapshot, in declaration order: dumping into one
		// screen must not hide the options from another.
		List<String> unusedOptionsCopy = Lists.newArrayList(this.unusedOptions);
		for (UnusedOptionDump queued : unusedOptionDumpQueue) {
			List<OptionMenuElement> elementsToInsert = new ArrayList<>();

			for (String optionId : unusedOptionsCopy) {
				try {
					OptionMenuElement element = OptionMenuElement.create(optionId, this, shaderProperties, shaderPackOptions);
					if (element != null) {
						elementsToInsert.add(element);

						if (element instanceof OptionMenuOptionElement) {
							this.notifyOptionAdded(optionId, (OptionMenuOptionElement) element);
						}
					}
				} catch (IllegalArgumentException error) {
					ShaderLogger.LOGGER.warn(error);

					elementsToInsert.add(OptionMenuElement.EMPTY);
				}
			}

			queued.elements().addAll(queued.index(), elementsToInsert);
		}
		unusedOptionDumpQueue.clear();

		// A [LINK] to a screen the pack never declares drops its row at render
		// time; warn once per dangling target so the typo is diagnosable (#2780).
		List<OptionMenuElementScreen> screens = new ArrayList<>();
		screens.add(mainScreen);
		screens.addAll(subScreens.values());
		for (OptionMenuElementScreen screen : screens) {
			for (OptionMenuElement element : screen.elements) {
				if (element instanceof OptionMenuLinkElement link
						&& !subScreens.containsKey(link.targetScreenId)
						&& !danglingLinkTargets.contains(link.targetScreenId)) {
					danglingLinkTargets.add(link.targetScreenId);
				}
			}
		}
		for (String target : danglingLinkTargets) {
			ShaderLogger.LOGGER.warn(
					"Unable to resolve shader pack option menu link \"[" + target
						+ "]\" defined in shaders.properties: no screen." + target + "= entry");
		}
	}

	// Screens will call this when they contain a "*" element, so that the list of
	// unused options can be added after all other screens have been resolved
	public void queueForUnusedOptionDump(int index, List<OptionMenuElement> elementList) {
		// A screen with more than one "*" stays one queue entry at its first
		// declaration position with the last insertion index, as before.
		for (int i = 0; i < unusedOptionDumpQueue.size(); i++) {
			if (unusedOptionDumpQueue.get(i).elements() == elementList) {
				unusedOptionDumpQueue.set(i, new UnusedOptionDump(elementList, index));
				return;
			}
		}
		unusedOptionDumpQueue.add(new UnusedOptionDump(elementList, index));
	}

	public void notifyOptionAdded(String optionId, OptionMenuOptionElement option) {
		if (usedOptions.add(optionId)) {
			usedOptionElements.add(option);
		}

		unusedOptions.remove(optionId);
	}
}
