package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The catalog's readers switch on each entry's key as the program name and
 * dereference the spec under it, while {@code program(name)} answers by key
 * alone. Construction therefore refuses a null key, a null spec, a blank
 * name, and a key that disagrees with {@code spec.programName()} — rows no
 * lookup could answer consistently — instead of filing them for the first
 * reader to trip over.
 */
class NonTerrainProgramCatalogContractTest {

    private static NonTerrainProgramCatalog.ProgramSpec spec(String name) {
        int[] module = {SpirvModuleBundle.SPIRV_MAGIC};
        return new NonTerrainProgramCatalog.ProgramSpec(
                name,
                SpirvModuleBundle.of(module, module),
                AttachmentFormatKey.of(new int[] {44}, 0, 0),
                BlendStateSpec.opaque(1),
                0.0f,
                DescriptorBindingPlan.empty(),
                true,
                false,
                DepthCompareOp.LESS,
                0);
    }

    @Test
    void nullKeyNullSpecAndBlankNameRefuse() {
        Map<String, NonTerrainProgramCatalog.ProgramSpec> nullKey = new LinkedHashMap<>();
        nullKey.put(null, spec("gbuffers_entities"));
        assertThrows(NullPointerException.class, () -> new NonTerrainProgramCatalog(nullKey));

        Map<String, NonTerrainProgramCatalog.ProgramSpec> nullSpec = new LinkedHashMap<>();
        nullSpec.put("gbuffers_entities", null);
        assertThrows(NullPointerException.class, () -> new NonTerrainProgramCatalog(nullSpec));

        assertThrows(IllegalArgumentException.class,
                () -> new NonTerrainProgramCatalog(Map.of("", spec(""))));
        assertThrows(IllegalArgumentException.class,
                () -> new NonTerrainProgramCatalog(Map.of("  ", spec("  "))));
    }

    @Test
    void keyDisagreeingWithSpecProgramNameRefuses() {
        // Filed under one name, stamped with another: program("gbuffers_block")
        // would answer a spec that calls itself gbuffers_entities, and a
        // key-switching reader would apply the block row's ruling to it.
        assertThrows(IllegalArgumentException.class, () -> new NonTerrainProgramCatalog(
                Map.of("gbuffers_block", spec("gbuffers_entities"))));
    }

    @Test
    void agreeingEntriesKeepOrderAndAnswerByName() {
        NonTerrainProgramCatalog.ProgramSpec entities = spec("gbuffers_entities");
        NonTerrainProgramCatalog.ProgramSpec shadow = spec("shadow");
        Map<String, NonTerrainProgramCatalog.ProgramSpec> programs = new LinkedHashMap<>();
        programs.put("gbuffers_entities", entities);
        programs.put("shadow", shadow);

        NonTerrainProgramCatalog catalog = new NonTerrainProgramCatalog(programs);
        programs.clear();

        assertEquals(java.util.List.of("gbuffers_entities", "shadow"),
                java.util.List.copyOf(catalog.programNames()));
        assertSame(entities, catalog.program("gbuffers_entities").orElseThrow());
        assertSame(shadow, catalog.allPrograms().get("shadow"));
        assertTrue(catalog.program("gbuffers_water").isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.allPrograms().put("gbuffers_water", spec("gbuffers_water")));
    }
}
