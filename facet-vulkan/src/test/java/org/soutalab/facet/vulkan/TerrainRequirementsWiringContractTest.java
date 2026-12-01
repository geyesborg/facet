package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the terrain vertex-requirements production wiring
 * (issue #429 section 8-2, ledger R-344). The wiring itself - compiler union,
 * ShaderPackAccess seat pushes, the driver's mesher/store hand-off, the
 * backend seat, the store's column materialization - lives inside
 * Minecraft- and device-bound methods that no unit test can drive, so, like
 * {@link TextureCensusWiringTest}, these pins are by source shape: they fail
 * if a refactor silently unwires a seat, which is exactly how the unwired
 * state this row was opened for arose. The behavioural ends of the chain are
 * pinned elsewhere (compiler union: FacetPackCompilerRequirementsUnionTest;
 * store columns: TerrainSectionStoreTest; tangent lowering:
 * FacetTerrainTransformerTest).
 */
class TerrainRequirementsWiringContractTest {

    private static final String COMPILER =
            "facet-vulkan/src/main/java/org/soutalab/facet/shader/compiler/FacetPackCompiler.java";
    private static final String PACK_ACCESS =
            "forge122/src/main/java/org/soutalab/facet/forge/ui/ShaderPackAccess.java";
    private static final String DRIVER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";
    private static final String MESHER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/SectionMesher.java";
    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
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

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void compilerDetectsRequirementsOverEveryTerrainKind() throws IOException {
        String compiler = read(COMPILER);
        assertTrue(compiler.contains("for (TerrainPassKind kind : TerrainPassKind.values())"),
                "the detection loop walks every terrain pass kind");
        assertTrue(compiler.contains("FacetTerrainTransformer.detectVertexRequirements(vsh)"),
                "each kind's original vertex source feeds the detection");
        assertTrue(compiler.contains("reqMcEntity, reqNormal, reqTangent, reqMidTex, reqMidBlock"),
                "the combined requirements are built from all five accumulated flags");
    }

    @Test
    void packAccessPushesTheCompiledRequirementsAtEverySupplySeat() throws IOException {
        String access = read(PACK_ACCESS);
        assertEquals(3, occurrences(access, "terrainPrograms().vertexRequirements()"),
                "activation, option recompile and dimension re-supply each push the compiled union");
        assertEquals(4, occurrences(access, "FacetTerrainDriver.setPackVertexRequirements("),
                "the three pushes plus the one clear inside clearTerrainPackSeats");
        assertEquals(1, occurrences(access, "FacetTerrainDriver.setPackVertexRequirements(null);"),
                "the clear hands null (the no-pack form) to the driver seat");
        assertEquals(4, occurrences(access, "clearTerrainPackSeats();"),
                "every path that leaves the runtime with no active pack clears the seats");
    }

    @Test
    void driverSeatDrivesBothTheMesherAndTheStore() throws IOException {
        String driver = read(DRIVER);
        assertTrue(driver.contains("public static void setPackVertexRequirements("),
                "the driver's requirements seat exists");
        assertTrue(driver.contains("new MesherOptions(base.leafMode(), true, packRequirements, false)"),
                "buildOptions overlays the pack's requirements (and packInUse) onto the mesher");
        assertTrue(driver.contains("backend.facet$lane1SetVertexRequirements(wantedRequirements);"),
                "ensureBuildSide hands the wanted requirements to the backend store seat");
    }

    @Test
    void backendSeatReachesTheStore() throws IOException {
        String adapter = read(ADAPTER);
        assertTrue(adapter.contains("facet$lane1().setVertexRequirements(requirements,"),
                "the backend adapter forwards the requirements to the Lane 1 frontend");
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains("this.store.setRequirements(this.appliedRequirements, timeline);"),
                "the frontend applies the requirements to the resident store");
    }

    @Test
    void mesherEmitsExactlyTheColumnsTheRequirementsAskFor() throws IOException {
        String mesher = read(MESHER);
        assertTrue(mesher.contains("options.requirements().needsAuxiliaryColumn()"),
                "the mc_Entity column is emitted under its requirement");
        assertTrue(mesher.contains("options.requirements().needsMidTexCoordColumn()"),
                "the mid-texcoord column is emitted under its requirement");
        assertTrue(mesher.contains("options.requirements().needsMidBlockColumn()"),
                "the mid-block column is emitted under its requirement");
    }
}
