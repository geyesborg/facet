package org.soutalab.facet.shader.shaderpack.option.menu;

import org.soutalab.facet.shader.shaderpack.ShaderProperties;
import org.soutalab.facet.shader.shaderpack.option.MergedBooleanOption;
import org.soutalab.facet.shader.shaderpack.option.MergedStringOption;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.util.Map;

public abstract class OptionMenuElement {
	public static final OptionMenuElement EMPTY = new OptionMenuElement() {};

	private static final String ELEMENT_EMPTY = "<empty>";
	private static final String ELEMENT_PROFILE = "<profile>";
    private static final String ELEMENT_PROFILE2 = "<profile2>";

	public static OptionMenuElement create(String elementString, OptionMenuContainer container, ShaderProperties shaderProperties, ShaderPackOptions shaderPackOptions) throws IllegalArgumentException {
		// The special screen tokens are fixed known words, recognised in
		// any case like the profile./screen. keys and boolean values
		// around them: <PROFILE> / <Empty> used to fall through to the
		// option lookup, warn as unresolved and leave an empty row.
		// Empty element
		if (ELEMENT_EMPTY.equalsIgnoreCase(elementString)) {
			return EMPTY;
		}
		// Profile element
		// NB: We don't want to add a profile element if there aren't profiles, even if it's requested. TODO: add this to diagnostics? (lp)
		if (ELEMENT_PROFILE.equalsIgnoreCase(elementString)) {
			// null indicates that the element should be forgotten (not treated as empty)
			return container.getProfiles().size() > 0 ? new OptionMenuProfileElement(container.getProfiles(), shaderPackOptions.getOptionSet(), shaderPackOptions.getOptionValues()) : null;
		}
        // Second profile element
        if (ELEMENT_PROFILE2.equalsIgnoreCase(elementString)) {
            // null indicates that the element should be forgotten (not treated as empty)
            return container.getProfiles2().size() > 0
                ? ProfileElementTracker.markSecondProfileSet(new OptionMenuProfileElement(container.getProfiles2(), shaderPackOptions.getOptionSet(), shaderPackOptions.getOptionValues()))
                : null;
        }
		// Link to sub screen element
		if (elementString.startsWith("[") && elementString.endsWith("]")) {
			return new OptionMenuLinkElement(elementString.substring(1, elementString.length() - 1));
		}

		Map<String, MergedBooleanOption> booleanOptions = shaderPackOptions.getOptionSet().getBooleanOptions();
		Map<String, MergedStringOption> stringOptions = shaderPackOptions.getOptionSet().getStringOptions();

		// Option elements (boolean and string), only succeed if the option is defined in the shader source
		if (booleanOptions.containsKey(elementString)) {
			return new OptionMenuBooleanOptionElement(elementString, container, shaderProperties, shaderPackOptions.getOptionValues(), booleanOptions.get(elementString).getOption());
		} else if (stringOptions.containsKey(elementString)) {
			return new OptionMenuStringOptionElement(elementString, container, shaderProperties, shaderPackOptions.getOptionValues(), stringOptions.get(elementString).getOption());
		}

		// Handled and ignored with log warning
		throw new IllegalArgumentException("Unable to resolve shader pack option menu element \"" + elementString + "\" defined in shaders.properties");
	}
}
