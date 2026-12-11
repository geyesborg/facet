package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MO-3 / MO-4 (multi-OS audit, 2026-11-30): case conversions over ASCII names
 * must not ride the default locale. Under a Turkish locale the locale-sensitive
 * forms rewrite 'I' to the dotless 'ı' (lowercase) and 'i' to 'İ' (uppercase),
 * so the GL vendor seat filed every vendor as UNKNOWN and the shaderpack
 * custom-image parses failed on names like "unsigned_int". The seats convert
 * with Locale.ROOT; the rest of ShaderProperties already did, and these pins
 * keep the remainder from drifting back.
 */
final class LocaleCaseConversionContractTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/";
    private static final String STATE_MANAGER = ROOT + "glcompat/GLStateManager.java";
    private static final String SHADER_PROPERTIES = ROOT + "shader/shaderpack/ShaderProperties.java";

    private Locale savedDefault;

    @BeforeEach
    void saveDefaultLocale() {
        this.savedDefault = Locale.getDefault();
    }

    @AfterEach
    void restoreDefaultLocale() {
        Locale.setDefault(this.savedDefault);
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    @DisplayName("MO-3: vendor matching survives a Turkish default locale in the ROOT form")
    void vendorMatchingSurvivesTurkishLocale() {
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        // The hazard is real, not theoretical: the locale-sensitive form rewrites
        // the capital I and the seat's contains() match misses every vendor name.
        assertEquals(Vendor.UNKNOWN, Vendor.getVendor("Intel Corporation".toLowerCase()),
                "the pre-fix form demonstrably misses under tr-TR");
        assertEquals(Vendor.INTEL, Vendor.getVendor("Intel Corporation".toLowerCase(Locale.ROOT)));
        assertEquals(Vendor.NVIDIA, Vendor.getVendor("NVIDIA Corporation".toLowerCase(Locale.ROOT)));
        assertEquals(Vendor.MESA, Vendor.getVendor("Mesa".toLowerCase(Locale.ROOT)));
        assertEquals(Vendor.AMD, Vendor.getVendor("AMD".toLowerCase(Locale.ROOT)));
    }

    @Test
    @DisplayName("MO-3: the vendor seat converts with Locale.ROOT and no bare form remains")
    void vendorSeatForm() throws IOException {
        String source = read(STATE_MANAGER);
        assertTrue(source.contains("Vendor.getVendor(glVendor.toLowerCase(Locale.ROOT))"),
                "the vendor seat lowercases with Locale.ROOT");
        assertFalse(source.contains(".toLowerCase()"),
                "no locale-sensitive lowercase remains in GLStateManager");
    }

    @Test
    @DisplayName("MO-4: custom images parse under a Turkish default locale")
    void customImagesParseUnderTurkishLocale(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) {
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        // The hazard is real, not theoretical: the locale-sensitive uppercase
        // rewrites the 'i' of "unsigned_int" to the dotted 'İ' and every parse
        // of an ASCII format name through the bare form fails.
        assertFalse("UNSIGNED_INT".equals("unsigned_int".toUpperCase()),
                "the pre-fix form demonstrably breaks under tr-TR");

        org.soutalab.facet.shader.shaderpack.include.IncludeGraph graph =
                new org.soutalab.facet.shader.shaderpack.include.IncludeGraph(tempDir,
                        com.google.common.collect.ImmutableList.of());
        org.soutalab.facet.shader.shaderpack.ShaderProperties properties =
                new org.soutalab.facet.shader.shaderpack.ShaderProperties(
                        "image.probe=none rgba rgba8 unsigned_int true false 64 64\n",
                        new org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions(graph, java.util.Map.of()),
                        java.util.List.of(), () -> false);
        assertTrue(properties.getCustomImages().containsKey("probe"),
                "the custom image parses with its ASCII format names under tr-TR");
    }

    // The negative half of the original pin - no locale-sensitive uppercase
    // anywhere in ShaderProperties - is an absence no execution can observe:
    // a regression on an unexercised parse line would not fail any drive.
    // It stays pinned in source as a documented structural exception.
    @Test
    @DisplayName("MO-4: no locale-sensitive uppercase remains in ShaderProperties")
    void noBareUppercaseRemainsInShaderProperties() throws IOException {
        String source = read(SHADER_PROPERTIES);
        assertFalse(source.contains(".toUpperCase()"),
                "no locale-sensitive uppercase remains in ShaderProperties");
    }
}
