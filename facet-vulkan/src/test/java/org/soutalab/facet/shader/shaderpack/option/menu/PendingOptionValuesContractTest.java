package org.soutalab.facet.shader.shaderpack.option.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.ShaderProperties;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.ProfileSet;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;
import org.soutalab.facet.shader.shaderpack.option.StringOption;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import com.google.common.collect.ImmutableList;

/**
 * The pack screen asks every option element for its pending-applied
 * {@link OptionValues} once per frame; materializing that answer - a full copy
 * of the applied values plus an {@code addAll} over every declared option -
 * costs O(option count) per row, which made each frame O(rows x options). The
 * elements now answer with a lazy pending-over-applied view whose reads match
 * the materialized merge exactly: pending wins on declared options, a pending
 * token equal to the default (or unreadable for a boolean) resets to default,
 * undeclared and null pending entries are ignored, and the materializing calls
 * still produce the merged values.
 */
class PendingOptionValuesContractTest {

    private static OptionSet optionSet() {
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/pending-values-test"), 0);
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "MODE", "[A B]", "A"));
        return builder.build();
    }

    private static ShaderProperties emptyShaderProperties() {
        IncludeGraph graph = new IncludeGraph(Path.of("/pending-values-test"), ImmutableList.of());
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());
        return new ShaderProperties("", options, List.of(), () -> false);
    }

    /** The answer the old per-row code produced: a materialized merged copy. */
    private static MutableOptionValues merged(OptionValues applied, Map<String, String> pending) {
        MutableOptionValues values = applied.mutableCopy();
        values.addAll(pending);
        return values;
    }

    private static void assertSameReads(String scenario, OptionValues expected, OptionValues actual) {
        OptionSet options = expected.getOptionSet();
        assertSame(options, actual.getOptionSet(), scenario + ": option set");
        for (String name : options.getBooleanOptions().keySet()) {
            assertEquals(expected.getBooleanValue(name), actual.getBooleanValue(name),
                    scenario + ": boolean " + name);
            assertEquals(expected.getBooleanValueOrDefault(name), actual.getBooleanValueOrDefault(name),
                    scenario + ": boolean-or-default " + name);
        }
        for (String name : options.getStringOptions().keySet()) {
            assertEquals(expected.getStringValue(name), actual.getStringValue(name),
                    scenario + ": string " + name);
            assertEquals(expected.getStringValueOrDefault(name), actual.getStringValueOrDefault(name),
                    scenario + ": string-or-default " + name);
        }
        assertEquals(expected.getBooleanValue("UNDECLARED"), actual.getBooleanValue("UNDECLARED"),
                scenario + ": undeclared boolean");
        assertEquals(expected.getStringValue("UNDECLARED"), actual.getStringValue("UNDECLARED"),
                scenario + ": undeclared string");
        assertEquals(expected.getOptionsChanged(), actual.getOptionsChanged(),
                scenario + ": options changed");
    }

    private static Map<String, Map<String, String>> scenarios() {
        Map<String, Map<String, String>> scenarios = new LinkedHashMap<>();
        scenarios.put("empty", Map.of());
        scenarios.put("nonDefaultBooleanWins", Map.of("BLOOM", "true"));
        scenarios.put("defaultBooleanResetsApplied", Map.of("SHADOWS", "true"));
        scenarios.put("unreadableBooleanResetsToDefault", Map.of("SHADOWS", "bogus"));
        scenarios.put("undeclaredNamesIgnored", Map.of("UNDECLARED", "x"));
        scenarios.put("defaultStringResetsApplied", Map.of("QUALITY", "LOW"));
        scenarios.put("uncheckedStringWins", Map.of("QUALITY", "bogus"));
        scenarios.put("mixed", Map.of("BLOOM", "true", "QUALITY", "LOW", "MODE", "B", "UNDECLARED", "x"));
        Map<String, String> nulls = new HashMap<>();
        nulls.put("SHADOWS", null);
        nulls.put("QUALITY", null);
        scenarios.put("nullPendingValuesKeepApplied", nulls);
        return scenarios;
    }

    @Test
    void pendingReadsMatchTheMaterializedMerge() {
        OptionSet options = optionSet();
        // Applied overrides: SHADOWS off (non-default), QUALITY HIGH (non-default).
        MutableOptionValues applied = new MutableOptionValues(options,
                Map.of("SHADOWS", "false", "QUALITY", "HIGH"));
        ShaderProperties shaderProperties = emptyShaderProperties();
        OptionMenuBooleanOptionElement optionElement = new OptionMenuBooleanOptionElement(
                "BLOOM", null, shaderProperties, applied,
                options.getBooleanOptions().get("BLOOM").getOption());
        OptionMenuProfileElement profileElement = new OptionMenuProfileElement(
                new ProfileSet(new LinkedHashMap<>()), options, applied);

        for (Map.Entry<String, Map<String, String>> scenario : scenarios().entrySet()) {
            Map<String, String> pending = scenario.getValue();
            MutableOptionValues expected = merged(applied, pending);
            assertSameReads(scenario.getKey(), expected,
                    optionElement.getPendingOptionValues(pending));
            assertSameReads(scenario.getKey(), expected,
                    profileElement.getPendingOptionValues(pending));
            // The materializing calls on the view still produce the merged values.
            assertSameReads(scenario.getKey() + ":mutableCopy", expected,
                    optionElement.getPendingOptionValues(pending).mutableCopy());
            assertSameReads(scenario.getKey() + ":toImmutable", expected.toImmutable(),
                    optionElement.getPendingOptionValues(pending).toImmutable());
        }
    }

    @Test
    void perRowPendingReadsDoNotCopyTheAppliedValues() {
        OptionSet options = optionSet();
        MutableOptionValues applied = new MutableOptionValues(options, Map.of());
        AtomicInteger copies = new AtomicInteger();
        OptionValues counting = new OptionValues() {
            @Override public OptionalBoolean getBooleanValue(String name) { return applied.getBooleanValue(name); }
            @Override public Optional<String> getStringValue(String name) { return applied.getStringValue(name); }
            @Override public int getOptionsChanged() { return applied.getOptionsChanged(); }
            @Override public MutableOptionValues mutableCopy() {
                copies.incrementAndGet();
                return applied.mutableCopy();
            }
            @Override public ImmutableOptionValues toImmutable() {
                copies.incrementAndGet();
                return applied.toImmutable();
            }
            @Override public OptionSet getOptionSet() { return applied.getOptionSet(); }
        };

        ShaderProperties shaderProperties = emptyShaderProperties();
        OptionMenuBooleanOptionElement optionElement = new OptionMenuBooleanOptionElement(
                "SHADOWS", null, shaderProperties, counting,
                options.getBooleanOptions().get("SHADOWS").getOption());
        OptionMenuProfileElement profileElement = new OptionMenuProfileElement(
                new ProfileSet(new LinkedHashMap<>()), options, counting);
        Map<String, String> pending = Map.of("BLOOM", "true");

        // One pass over a screen's option rows: neither element may materialize.
        for (int i = 0; i < 32; i++) {
            optionElement.getPendingOptionValues(pending).getBooleanValueOrDefault("SHADOWS");
            profileElement.getPendingOptionValues(pending).getStringValueOrDefault("QUALITY");
        }
        assertEquals(0, copies.get(),
                "pending-applied reads must not copy the applied option values per row");
    }

    @Test
    void containerBuiltElementsReadPendingWithoutCopying(@TempDir Path root) throws IOException {
        Path shaders = root.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), """
                #define SHADOWS
                #define BLOOM
                #define QUALITY 1 //[LOW HIGH]
                #ifdef BLOOM
                #endif
                #ifdef SHADOWS
                #endif
                void main() {}
                """);
        IncludeGraph graph = new IncludeGraph(root,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh")));
        ShaderPackOptions packOptions = new ShaderPackOptions(graph, Map.of());
        ShaderProperties shaderProperties = new ShaderProperties("screen=*\n", packOptions, List.of(), () -> false);
        OptionMenuContainer container = new OptionMenuContainer(
                shaderProperties, packOptions, new ProfileSet(new LinkedHashMap<>()));

        Map<String, String> pending = Map.of("SHADOWS", "true", "BLOOM", "true");
        OptionValues expected = merged(packOptions.getOptionValues(), pending);
        for (OptionMenuElement element : container.mainScreen.elements) {
            if (element instanceof OptionMenuOptionElement option) {
                assertSameReads("container element " + option.optionId, expected,
                        option.getPendingOptionValues(pending));
            }
        }
    }
}
