package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

/**
 * Editing a {@code const} option line split the line at the {@code =}
 * into two substring copies, searched the second copy for the default
 * value, spliced that copy, and concatenated the halves back together,
 * so every applied const option copied its line several times. The
 * edit now finds the first occurrence of the default at or after the
 * {@code =} in the line itself and splices the new value in one
 * presized builder pass over those bounds; no occurrence returns the
 * line unchanged. The literal rulings are unchanged: only the first
 * occurrence after the {@code =} changes, so a default spelling inside
 * the option name or the trailing bracket comment is untouched, and
 * metacharacters in either value stay literal.
 */
class OptionAnnotatedSourceConstEditBoundsContractTest {

    private static OptionValues values(Map<String, String> strings,
                                       Map<String, Boolean> booleans) {
        return new OptionValues() {
            @Override
            public OptionalBoolean getBooleanValue(String name) {
                Boolean value = booleans.get(name);
                return value == null ? OptionalBoolean.DEFAULT
                        : value ? OptionalBoolean.TRUE : OptionalBoolean.FALSE;
            }

            @Override
            public Optional<String> getStringValue(String name) {
                return Optional.ofNullable(strings.get(name));
            }

            @Override
            public int getOptionsChanged() {
                return strings.size() + booleans.size();
            }

            @Override
            public MutableOptionValues mutableCopy() {
                return null;
            }

            @Override
            public ImmutableOptionValues toImmutable() {
                return null;
            }

            @Override
            public OptionSet getOptionSet() {
                return null;
            }
        };
    }

    @Test
    void constStringEditChangesOnlyTheValueAfterEquals() {
        // The default spelling also occurs inside the option name and
        // in the trailing bracket list; only the value changes. The
        // name must be a recognised const option or the declaration is
        // ignored entirely, so this uses a generated per-buffer name.
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const int colortex0Format = 0; // [0 1]\n");

        assertEquals("const int colortex0Format = 1; // [0 1]\n",
                source.apply(values(Map.of("colortex0Format", "1"), Map.of())));
    }

    @Test
    void constBooleanEditChangesOnlyTheValueAfterEquals() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const bool shadowHardwareFiltering = true; // [true false]\n");

        assertEquals("const bool shadowHardwareFiltering = false; // [true false]\n",
                source.apply(values(Map.of(), Map.of("shadowHardwareFiltering", false))));
    }

    @Test
    void constStringEditKeepsMetacharactersLiteral() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const float ambientOcclusionLevel = 0.5; // [0.5 1.0]\n");

        assertEquals("const float ambientOcclusionLevel = $1\\path; // [0.5 1.0]\n",
                source.apply(values(Map.of("ambientOcclusionLevel", "$1\\path"), Map.of())));
    }

    @Test
    void constStringEditOnLongLineKeepsTheRestExact() {
        String padding = "padding ".repeat(60);
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const int shadowMapResolution = 1024; // " + padding + "[1024 2048]\n");

        assertEquals("const int shadowMapResolution = 2048; // " + padding + "[1024 2048]\n",
                source.apply(values(Map.of("shadowMapResolution", "2048"), Map.of())));
    }

    @Test
    void constEditScansBoundsInTheLineInsteadOfSplittingIt() throws IOException {
        // Structural pin, labelled as such: the copy count is not
        // observable through the edited line, only through the scan.
        // The edit must not split the line into substring copies.
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/shader/"
                        + "shaderpack/option/OptionAnnotatedSource.java"))
                .replace("\r\n", "\n");
        int start = source.indexOf("private String editConst(");
        int end = source.indexOf("\n\t// GLSL whitespace", start);
        assertTrue(start >= 0 && end > start, "editConst must exist");
        String edit = source.substring(start, end);
        assertTrue(edit.contains("line.indexOf(currentValue, equalsIndex)"),
                "the default must be searched in the line from the equals sign");
        assertFalse(edit.contains("String firstPart"),
                "no first-half substring copy");
        assertFalse(edit.contains("String secondPart"),
                "no second-half substring copy");
    }

    private static Path findRepoFile(String relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get(relative);
    }
}
