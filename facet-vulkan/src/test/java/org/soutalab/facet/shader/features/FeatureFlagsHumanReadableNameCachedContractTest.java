package org.soutalab.facet.shader.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * {@code getHumanReadableName} rebuilt the title-case form of a fixed
 * enum constant name with a fresh builder on every read, even though
 * there are only twelve constants and the answer never changes. The
 * title-case form is now built once per constant in the constructor
 * and the getter returns that same string. The readable names
 * themselves are unchanged, including {@code SSBO} reading
 * {@code Ssbo}; the existing human-readable-name contract test pins
 * every spelling against the old form.
 */
class FeatureFlagsHumanReadableNameCachedContractTest {

    @Test
    void everyFlagReturnsTheSameCachedInstance() {
        for (FeatureFlags flag : FeatureFlags.values()) {
            assertSame(flag.getHumanReadableName(), flag.getHumanReadableName(),
                    flag.name());
        }
    }

    @Test
    void cachedNamesAreExact() {
        assertEquals("Separate Hardware Samplers",
                FeatureFlags.SEPARATE_HARDWARE_SAMPLERS.getHumanReadableName());
        assertEquals("Ssbo", FeatureFlags.SSBO.getHumanReadableName());
        assertEquals("Block Emission Attribute",
                FeatureFlags.BLOCK_EMISSION_ATTRIBUTE.getHumanReadableName());
        assertEquals("Unknown", FeatureFlags.UNKNOWN.getHumanReadableName());
    }

    @Test
    void readableNameIsBuiltOnceInTheConstructor() throws IOException {
        // Structural pin, labelled as such: the build count is only
        // observable through identity (above) and the scan itself.
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/shader/"
                        + "features/FeatureFlags.java"))
                .replace("\r\n", "\n");
        assertTrue(source.contains(
                "this.humanReadableName = titleCase(name());"),
                "the title-case form must be built once per constant");
        int start = source.indexOf("public String getHumanReadableName()");
        int end = source.indexOf("\n    }", start);
        assertTrue(start >= 0 && end > start, "getter must exist");
        String getter = source.substring(start, end);
        assertTrue(getter.contains("return humanReadableName;"),
                "the getter must return the cached field");
        assertTrue(!getter.contains("StringBuilder"),
                "the getter must not rebuild the name");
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
