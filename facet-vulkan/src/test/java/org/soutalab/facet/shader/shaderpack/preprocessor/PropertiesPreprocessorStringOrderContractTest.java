package org.soutalab.facet.shader.shaderpack.preprocessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Table seat: {@code PropertiesPreprocessor.getStringValues} collected the
 * string options into a {@code HashMap}, so its iteration - which feeds the
 * macro list and therefore the preprocessed-source cache key digest, the
 * jcpp {@code addMacro} order and the bad-macro warning order - ran in
 * hash-bucket order instead of {@code getStringOptions()} order, while
 * {@code getBooleanValues} preserves boolean order in a list. The table is
 * now a {@code LinkedHashMap}. {@code getStringValues} is private and its
 * only caller needs a full {@code ShaderPackOptions} graph, so the wiring
 * is pinned at the source seam and the order semantics the consumers rely
 * on are executed directly with names whose hash-bucket order differs from
 * insertion order.
 */
class PropertiesPreprocessorStringOrderContractTest {

    private static final String PREPROCESSOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/shader/shaderpack/preprocessor/"
                    + "PropertiesPreprocessor.java";

    private static String source() throws Exception {
        for (String candidate : new String[] {PREPROCESSOR, "../" + PREPROCESSOR}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return Files.readString(path).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("cannot locate " + PREPROCESSOR + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void stringValuesTablePreservesOptionOrder() throws Exception {
        String preprocessor = source();
        assertTrue(preprocessor.contains(
                        "Map<String, String> stringValues = new LinkedHashMap<>();"),
                "getStringValues does not collect into a LinkedHashMap");
        assertFalse(preprocessor.contains("new HashMap<>()"),
                "a HashMap is still constructed in PropertiesPreprocessor");
        // Both iterated consumers stay wired to the same table: the macro
        // list (cache key) and the addMacro pass.
        assertEquals(2, preprocessor.split("stringValues\\.forEach", -1).length - 1,
                "stringValues must feed exactly the macro list and the addMacro pass");
    }

    @Test
    void insertionOrderSurvivesWhereHashOrderWouldScramble() {
        // Declaration order a pack might use; at HashMap's default capacity
        // these names bucket as CLOUD_STYLE, DOF_QUALITY, BLOOM_MODE,
        // FOG_TYPE, SSR_MODE, SHADOW_QUALITY, AO_LEVEL, WATER_MODE.
        List<String> declared = List.of(
                "SHADOW_QUALITY", "WATER_MODE", "CLOUD_STYLE", "FOG_TYPE",
                "AO_LEVEL", "BLOOM_MODE", "DOF_QUALITY", "SSR_MODE");
        Map<String, String> stringValues = new LinkedHashMap<>();
        for (String name : declared) {
            stringValues.put(name, "LOW");
        }
        List<String> macroOrder = new ArrayList<>();
        stringValues.forEach((name, value) -> macroOrder.add(name));
        assertEquals(declared, macroOrder,
                "macro/cache-key order must follow option order, not hash buckets");

        // Re-putting an existing name (a merged redefinition) keeps its
        // first position and takes the new value.
        stringValues.put("CLOUD_STYLE", "HIGH");
        assertEquals(declared, new ArrayList<>(stringValues.keySet()));
        assertEquals("HIGH", stringValues.get("CLOUD_STYLE"));
    }
}
