package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * INT-20: the numeric dimension ID behind the legacy {@code world<id>} folder fallback must be
 * a pure function of the name's canonical key. A custom dimension whose name merely contains
 * "end" or "nether" as a substring must never claim the End's or the Nether's folder.
 */
class PackDimensionIdContractTest {

    private static final String SIMPLE_VSH = """
            #version 120
            void main() {
                gl_Position = ftransform();
            }
            """;

    private static final String SIMPLE_FSH = """
            #version 120
            void main() {
                gl_FragData[0] = vec4(1.0);
            }
            """;

    @Test
    void fromNameResolvesOnlyWholeNameVanillaMatches() {
        assertEquals(Optional.of(DimensionId.OVERWORLD), DimensionId.fromName("overworld"));
        assertEquals(Optional.of(DimensionId.OVERWORLD), DimensionId.fromName("minecraft:overworld"));
        assertEquals(Optional.of(DimensionId.NETHER), DimensionId.fromName("nether"));
        assertEquals(Optional.of(DimensionId.NETHER), DimensionId.fromName("the_nether"));
        assertEquals(Optional.of(DimensionId.NETHER), DimensionId.fromName("minecraft:the_nether"));
        assertEquals(Optional.of(DimensionId.END), DimensionId.fromName("end"));
        assertEquals(Optional.of(DimensionId.END), DimensionId.fromName("The End"));
        assertEquals(Optional.of(DimensionId.END), DimensionId.fromName("minecraft:the_end"));

        // Substring lookalikes are custom dimensions, not vanilla ones.
        assertEquals(Optional.empty(), DimensionId.fromName("legend"));
        assertEquals(Optional.empty(), DimensionId.fromName("endless_depths"));
        assertEquals(Optional.empty(), DimensionId.fromName("the_nether_realm"));
        assertEquals(Optional.empty(), DimensionId.fromName("netherite_caverns"));
        assertEquals(Optional.empty(), DimensionId.fromName("end_of_the_nether"));
        assertEquals(Optional.empty(), DimensionId.fromName("twilight_forest"));
    }

    @Test
    void controlBlankNamesDoNotCollapseOntoTheNumericFallback() {
        // String.isBlank reads Unicode whitespace and FS-GS-RS-US as
        // blank, so these custom names used to collapse onto the
        // numeric key instead of passing through untouched.
        assertEquals("\u001c", DimensionId.canonicalize("\u001c", -1));
        assertEquals("\u2003", DimensionId.canonicalize("\u2003", 1));
        assertEquals("\u0001", DimensionId.canonicalize("\u0001", 7));
        // Null and ASCII-blank names still take the numeric fallback,
        // and vanilla aliases still fold.
        assertEquals("minecraft:the_nether", DimensionId.canonicalize(null, -1));
        assertEquals("minecraft:overworld", DimensionId.canonicalize("  \t", 0));
        assertEquals("legacy:dimension_7", DimensionId.canonicalize("", 7));
        assertEquals("minecraft:the_end", DimensionId.canonicalize("The End", 0));
        assertEquals("twilight_forest", DimensionId.canonicalize("twilight_forest", -1));
    }

    @Test
    void legacyPackSubstringNamesDoNotStealVanillaFolders(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, null);
        writeProgram(shaders, "world0");
        writeProgram(shaders, "world-1");
        writeProgram(shaders, "world1");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        // Vanilla names still resolve to their legacy folders.
        assertEquals("world0", pack.folderForDimension("overworld"));
        assertEquals("world0", pack.folderForDimension("minecraft:overworld"));
        assertEquals("world-1", pack.folderForDimension("minecraft:the_nether"));
        assertEquals("world-1", pack.folderForDimension("nether"));
        assertEquals("world1", pack.folderForDimension("minecraft:the_end"));
        assertEquals("world1", pack.folderForDimension("The End"));

        // Names merely containing "end" / "nether" fall to the legacy default (world0),
        // never to the End's or the Nether's folder.
        assertEquals("world0", pack.folderForDimension("legend"));
        assertEquals("world0", pack.folderForDimension("endless_depths"));
        assertEquals("world0", pack.folderForDimension("the_nether_realm"));
        assertEquals("world0", pack.folderForDimension("netherite_caverns"));
        assertEquals("world0", pack.folderForDimension("end_of_the_nether"));
        assertEquals("world0", pack.folderForDimension("twilight_forest"));
    }

    @Test
    void propertiesPackUnmappedNamesDoNotStealMappedFolders(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, null);
        writeProgram(shaders, "world1");
        writeProgram(shaders, "custom_dim");
        Files.writeString(shaders.resolve("dimension.properties"), """
                dimension.world1="Some Other Dimension"
                dimension.custom_dim="Twilight Forest"
                """, StandardCharsets.UTF_8);

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        // Explicit dimension.properties mappings resolve by canonical name.
        assertEquals("custom_dim", pack.folderForDimension("Twilight Forest"));
        assertEquals("world1", pack.folderForDimension("Some Other Dimension"));

        // An unmapped name merely containing "end" / "nether" must not claim world1
        // through the numeric fallback: world1 belongs to another dimension here,
        // so these names render the base shaders.
        assertNull(pack.folderForDimension("legend"));
        assertNull(pack.folderForDimension("the_nether_realm"));
    }

    @Test
    void uppercaseLegacyWorldFoldersResolve(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, null);
        writeProgram(shaders, "WORLD0");
        writeProgram(shaders, "WORLD-1");
        writeProgram(shaders, "WORLD1");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        // The actual pack spelling is carried through, not the canonical lowercase.
        assertEquals("WORLD0", pack.folderForDimension("minecraft:overworld"));
        assertEquals("WORLD-1", pack.folderForDimension("minecraft:the_nether"));
        assertEquals("WORLD1", pack.folderForDimension("minecraft:the_end"));
        // An unknown dimension falls to the uppercase legacy default.
        assertEquals("WORLD0", pack.folderForDimension("twilight_forest"));
    }

    @Test
    void canonicalLowercaseWorldFolderWinsBothShip(@TempDir Path shaders) throws IOException {
        writeProgram(shaders, null);
        writeProgram(shaders, "world0");
        writeProgram(shaders, "WORLD0");

        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());

        assertEquals("world0", pack.folderForDimension("minecraft:overworld"));
    }

    private static void writeProgram(Path shaders, String folder) throws IOException {
        Path dir = folder == null ? shaders : shaders.resolve(folder);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("final.fsh"), SIMPLE_FSH, StandardCharsets.UTF_8);
    }
}
