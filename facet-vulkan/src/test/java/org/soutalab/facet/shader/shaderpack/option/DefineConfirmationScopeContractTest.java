package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;

import com.google.common.collect.ImmutableList;

/**
 * A boolean #define is only a configurable option when the same "logical
 * file" - a program plus everything reachable through its #include edges -
 * both defines and tests it. The reference pool used to cover the whole
 * graph (the weakly-connected-components split is unimplemented and returns
 * one component), so an #ifdef in a different program's translation unit -
 * one that never sees the define - confirmed it anyway and minted a menu
 * option nothing reads.
 */
class DefineConfirmationScopeContractTest {

    private static ShaderPackOptions options(Path root) throws IOException {
        Path shaders = root.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), """
                #include "common.glsl"
                #define BLOOM
                #define SHADOW
                void main() {}
                """);
        Files.writeString(shaders.resolve("final.fsh"), """
                #include "common.glsl"
                #ifdef BLOOM
                #endif
                void main() {}
                """);
        // Shared by both programs: a reference here sits inside every
        // includer's logical file, so it legitimately confirms SHADOW.
        Files.writeString(shaders.resolve("common.glsl"), """
                #ifdef SHADOW
                #endif
                """);
        Files.writeString(shaders.resolve("deferred.fsh"), """
                #define TONEMAP
                #ifdef TONEMAP
                #endif
                void main() {}
                """);
        IncludeGraph graph = new IncludeGraph(root, ImmutableList.of(
                AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh"),
                AbsolutePackPath.fromAbsolutePath("/shaders/final.fsh"),
                AbsolutePackPath.fromAbsolutePath("/shaders/deferred.fsh")));
        return new ShaderPackOptions(graph, Map.of());
    }

    @Test
    void aReferenceInAnotherProgramsTranslationUnitDoesNotConfirm(@TempDir Path root) throws IOException {
        OptionSet set = options(root).getOptionSet();

        assertFalse(set.getBooleanOptions().containsKey("BLOOM"),
                "final.fsh's #ifdef never sees composite.fsh's #define - the option is a no-op");
    }

    @Test
    void aReferenceInASharedIncludeConfirmsEveryIncluder(@TempDir Path root) throws IOException {
        OptionSet set = options(root).getOptionSet();

        assertTrue(set.getBooleanOptions().containsKey("SHADOW"),
                "common.glsl is inside composite.fsh's logical file, so its #ifdef sees the define");
    }

    @Test
    void aReferenceInTheSameFileStillConfirms(@TempDir Path root) throws IOException {
        OptionSet set = options(root).getOptionSet();

        assertTrue(set.getBooleanOptions().containsKey("TONEMAP"));
    }
}
