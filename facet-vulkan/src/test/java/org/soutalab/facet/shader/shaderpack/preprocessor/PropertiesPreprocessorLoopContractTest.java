package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.anarres.cpp.PreprocessorCommand;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The directive-name table is built with a plain loop instead of a
 * stream pipeline at class load: same names, same jcpp enum order
 * (cleanLine recognises a directive by the first name matching at a
 * word boundary), still frozen against writes.
 */
class PropertiesPreprocessorLoopContractTest {

    @Test
    void namesMatchTheOriginalStreamDerivation() {
        List<String> expected = Arrays.stream(PreprocessorCommand.values())
                .map(command -> command.name().replace("PP_", "").toLowerCase(Locale.ROOT))
                .toList();
        assertEquals(expected, PropertiesPreprocessor.DIRECTIVE_NAMES);
        assertEquals(PreprocessorCommand.values().length,
                PropertiesPreprocessor.DIRECTIVE_NAMES.size());
    }

    @Test
    void knownDirectivesPresentAndLowerCase() {
        for (String known : List.of("define", "undef", "ifdef", "ifndef",
                "if", "elif", "else", "endif", "error", "include")) {
            assertTrue(PropertiesPreprocessor.DIRECTIVE_NAMES.contains(known), known);
        }
        for (String name : PropertiesPreprocessor.DIRECTIVE_NAMES) {
            assertEquals(name.toLowerCase(Locale.ROOT), name);
            assertTrue(!name.startsWith("pp_"), name);
        }
    }

    @Test
    void tableRefusesWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> PropertiesPreprocessor.DIRECTIVE_NAMES.set(0, "renamed"));
        assertThrows(UnsupportedOperationException.class,
                () -> PropertiesPreprocessor.DIRECTIVE_NAMES.add("extra"));
        assertThrows(UnsupportedOperationException.class,
                () -> PropertiesPreprocessor.DIRECTIVE_NAMES.remove(0));
        assertThrows(UnsupportedOperationException.class,
                PropertiesPreprocessor.DIRECTIVE_NAMES::clear);
    }

    @Test
    void loopMatchesStreamOverRandomizedCommandLists() {
        // The loop shape itself, over randomized enum picks (with
        // repeats), against the original stream expression.
        PreprocessorCommand[] all = PreprocessorCommand.values();
        Random random = new Random(0x322L);
        for (int trial = 0; trial < 500; trial++) {
            int n = random.nextInt(all.length * 2 + 1);
            List<PreprocessorCommand> picks = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                picks.add(all[random.nextInt(all.length)]);
            }
            List<String> viaStream = picks.stream()
                    .map(command -> command.name().replace("PP_", "").toLowerCase(Locale.ROOT))
                    .toList();
            List<String> viaLoop = new ArrayList<>(picks.size());
            for (PreprocessorCommand command : picks) {
                viaLoop.add(command.name().replace("PP_", "").toLowerCase(Locale.ROOT));
            }
            assertEquals(viaStream, List.copyOf(viaLoop));
        }
    }
}
