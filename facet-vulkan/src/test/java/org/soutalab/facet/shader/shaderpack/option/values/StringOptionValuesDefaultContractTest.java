package org.soutalab.facet.shader.shaderpack.option.values;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.StringOption;

/**
 * A string option at its default has no override entry, so the default
 * lookup resolves the declared default; a name the option set does not
 * declare used to dereference a null map entry and throw instead of
 * mirroring the boolean fallback (warn, then read a fixed fallback).
 * Unknown string options now warn and read as the empty string, while
 * declared options keep resolving their default or applied override.
 */
class StringOptionValuesDefaultContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/option-values-test"), 0);
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    private static PendingOptionValues pending(Map<String, String> applied, Map<String, String> edits) {
        OptionSet options = options();
        MutableOptionValues base = new MutableOptionValues(options, applied);
        return new PendingOptionValues(base.toImmutable(), edits);
    }

    @Test
    void mutableValuesResolveKnownDefaultAndOverride() {
        MutableOptionValues defaults = new MutableOptionValues(options(), Map.of());
        assertEquals("LOW", defaults.getStringValueOrDefault("QUALITY"));

        MutableOptionValues overridden = new MutableOptionValues(options(), Map.of("QUALITY", "HIGH"));
        assertEquals("HIGH", overridden.getStringValueOrDefault("QUALITY"));
    }

    @Test
    void mutableValuesFallBackOnUnknownOption() {
        MutableOptionValues values = new MutableOptionValues(options(), Map.of());
        assertEquals("", values.getStringValueOrDefault("UNKNOWN"));
    }

    @Test
    void pendingViewResolvesKnownDefaultAndOverride() {
        assertEquals("LOW", pending(Map.of(), Map.of()).getStringValueOrDefault("QUALITY"));
        assertEquals("LOW", pending(Map.of(), Map.of("QUALITY", "LOW")).getStringValueOrDefault("QUALITY"));
        assertEquals("HIGH", pending(Map.of(), Map.of("QUALITY", "HIGH")).getStringValueOrDefault("QUALITY"));
        assertEquals("HIGH", pending(Map.of("QUALITY", "HIGH"), Map.of()).getStringValueOrDefault("QUALITY"));
    }

    @Test
    void pendingViewFallsBackOnUnknownOption() {
        PendingOptionValues view = pending(Map.of(), Map.of("UNKNOWN", "HIGH"));
        assertEquals("", view.getStringValueOrDefault("UNKNOWN"));
    }
}
