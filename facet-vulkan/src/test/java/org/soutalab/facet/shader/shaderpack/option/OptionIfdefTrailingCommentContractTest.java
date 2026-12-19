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
 * {@code #ifdef OPTION // comment} (and {@code #ifndef}) confirms the boolean option like the
 * bare form does. It used to return without recording the reference, so the option vanished
 * from the settings screen and program gates read it as unknown, while a define line with a
 * trailing comment was accepted. A trailing non-comment token still does not confirm.
 */
class OptionIfdefTrailingCommentContractTest {

    private static boolean referenced(String directiveLine) {
        return new OptionAnnotatedSource("//#define BLOOM\n" + directiveLine + "\n#endif\n")
                .getBooleanDefineReferences().containsKey("BLOOM");
    }

    @Test
    void trailingCommentsStillConfirmTheReference() {
        assertTrue(referenced("#ifdef BLOOM"), "bare control");
        assertTrue(referenced("#ifdef BLOOM // toggle"));
        assertTrue(referenced("#ifdef BLOOM// toggle"));
        assertTrue(referenced("#ifdef BLOOM /* toggle */"));
        assertTrue(referenced("#ifdef BLOOM /* a */ /* b */ // c"));
        assertTrue(referenced("#ifndef BLOOM // toggle"));
        assertTrue(referenced("   #ifdef   BLOOM   //   toggle   "));
    }

    @Test
    void aTrailingNonCommentTokenStillDoesNotConfirm() {
        assertFalse(referenced("#ifdef BLOOM junk"));
        assertFalse(referenced("#ifdef BLOOM /* open comment"));
        assertFalse(referenced("#ifdef BLOOM /* a */ junk"));
        assertFalse(referenced("#ifdef BLOOM /"));
    }

    @Test
    void theOptionReachesTheOptionSetThroughShaderPackOptions(@TempDir Path root) throws IOException {
        Path shaders = root.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), """
                //#define BLOOM
                //#define SHADOWS
                #ifdef BLOOM // toggle
                #endif
                #ifdef SHADOWS junk
                #endif
                void main() {}
                """);
        IncludeGraph graph = new IncludeGraph(root,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh")));
        OptionSet set = new ShaderPackOptions(graph, Map.of()).getOptionSet();

        assertTrue(set.isBooleanOption("BLOOM"), "the commented #ifdef confirms BLOOM");
        assertFalse(set.isBooleanOption("SHADOWS"), "a junk-trailed #ifdef does not confirm SHADOWS");
    }
}
