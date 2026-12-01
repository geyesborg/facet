package org.soutalab.facet.shader.shaderpack.option.menu;

import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.Profile;
import org.soutalab.facet.shader.shaderpack.option.ProfileSet;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

public class OptionMenuProfileElement extends OptionMenuElement {
	public final ProfileSet profiles;
	public final OptionSet options;

	private final OptionValues packAppliedValues;

	public OptionMenuProfileElement(ProfileSet profiles, OptionSet options, OptionValues packAppliedValues) {
		this.profiles = profiles;
		this.options = options;
		this.packAppliedValues = packAppliedValues;
	}

	/**
	 * @param pendingValues values currently pending application, owned by the
	 * runtime's pack-options flow (the Iris facade queue in the original design;
	 * wiring it up belongs to the pack runtime, not this option model)
	 * @return an {@link OptionValues} that also contains values currently
	 * pending application.
	 */
	public OptionValues getPendingOptionValues(java.util.Map<String, String> pendingValues) {
		MutableOptionValues values = packAppliedValues.mutableCopy();
		values.addAll(pendingValues);

		return values;
	}

	/**
	 * Applies a profile to the pending values with replacement semantics: every
	 * option of this element's option set first returns to its default (its
	 * pending entry is dropped), then the profile's own values are put in.
	 *
	 * <p>Merging the profile's values into whatever pending already held (the
	 * previous behavior) left the previous profile's - and the user's manual -
	 * values in place for every option the new profile does not constrain, so
	 * the screen showed the new profile's name while the pack compiled with the
	 * old profile's values (BH8-3). Values naming options outside the set are
	 * dropped instead of being carried into the saved overrides, where they
	 * would outlive the pack they were written for.
	 */
	public void applyProfile(Profile profile, java.util.Map<String, String> pendingValues) {
		for (String name : options.getBooleanOptions().keySet()) {
			pendingValues.remove(name);
		}

		for (String name : options.getStringOptions().keySet()) {
			pendingValues.remove(name);
		}

		profile.optionValues.forEach((name, value) -> {
			if (options.getBooleanOptions().containsKey(name)
					|| options.getStringOptions().containsKey(name)) {
				pendingValues.put(name, value);
			}
		});
	}
}
