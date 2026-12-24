package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ProgramSet}'s array getters handed out the loaded tables
 * themselves, so a holder writing one slot - or, for the two-dimensional
 * compute tables, a whole row or a slot inside a row - rewrote the program
 * set every later compile reads, with no reload in between. The getters now
 * hand out shallow copies: the {@link ProgramSource}/{@link ComputeSource}
 * elements are shared, the tables are not.
 */
class ProgramSetArrayGettersContractTest {

    private static ProgramSet programSet(Path tempDir) throws IOException {
        Path shaders = Files.createDirectories(tempDir.resolve("shaders"));
        Files.writeString(shaders.resolve("composite.vsh"),
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("composite.fsh"),
                "#version 120\nvoid main() { gl_FragColor = vec4(0.5); }\n");
        ShaderPack pack = new ShaderPack(shaders, Map.of(), List.of());
        return pack.getProgramSet("minecraft:overworld");
    }

    private static <T> void assertTableIsCopied(String getter, Supplier<T[]> ask) {
        T[] first = ask.get();
        T[] second = ask.get();
        assertNotSame(first, second, getter + " hands out the same table twice");
        assertEquals(first.length, second.length, getter + " copy changed length");
        if (first.length > 0) {
            assertSame(first[0], second[0], getter + " copy must share its elements");
            Object held = first[0];
            first[0] = null;
            assertSame(held, ask.get()[0],
                    getter + " slot write through a handed-out table moved the loaded set");
        }
    }

    private static <T> void assertRowsAreCopied(String getter, Supplier<T[][]> ask) {
        T[][] first = ask.get();
        T[][] second = ask.get();
        assertNotSame(first, second, getter + " hands out the same table twice");
        assertEquals(first.length, second.length, getter + " copy changed length");
        if (first.length > 0 && first[0] != null) {
            assertNotSame(first[0], second[0], getter + " hands out the same row twice");
            if (first[0].length > 0) {
                assertSame(first[0][0], second[0][0], getter + " copy must share its elements");
                Object held = first[0][0];
                first[0][0] = null;
                assertSame(held, ask.get()[0][0],
                        getter + " row-slot write through a handed-out table moved the loaded set");
            }
            T[] heldRow = first[0];
            first[0] = null;
            assertNotNull(ask.get()[0],
                    getter + " row write through a handed-out table moved the loaded set");
            assertEquals(heldRow.length, ask.get()[0].length,
                    getter + " row write changed the loaded row");
        }
    }

    @Test
    void arrayGettersHandOutCopiesNotTheLoadedTables(@TempDir Path tempDir) throws IOException {
        ProgramSet programs = programSet(tempDir);

        assertTableIsCopied("getShadowComposite", programs::getShadowComposite);
        assertTableIsCopied("getSetup", programs::getSetup);
        assertTableIsCopied("getBegin", programs::getBegin);
        assertTableIsCopied("getPrepare", programs::getPrepare);
        assertTableIsCopied("getDeferred", programs::getDeferred);
        assertTableIsCopied("getComposite", programs::getComposite);
        assertTableIsCopied("getShadowCompute", programs::getShadowCompute);
        assertTableIsCopied("getFinalCompute", programs::getFinalCompute);

        assertRowsAreCopied("getBeginCompute", programs::getBeginCompute);
        assertRowsAreCopied("getShadowCompCompute", programs::getShadowCompCompute);
        assertRowsAreCopied("getPrepareCompute", programs::getPrepareCompute);
        assertRowsAreCopied("getDeferredCompute", programs::getDeferredCompute);
        assertRowsAreCopied("getCompositeCompute", programs::getCompositeCompute);
    }
}
