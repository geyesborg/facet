package org.soutalab.facet.glcompat.ffp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.ClipControlState;

/**
 * The clip-depth contract of the FFP vertex shader (seam census C-1): every other
 * path that writes the shared depth image remaps GL clip z from [-1, 1] to Vulkan's
 * [0, 1] - Lane 2 through its projection, the terrain through its, the guest-shader
 * translator through an epilogue statement - while the FFP generator emitted the GL
 * position unchanged, so fixed-function draws depth-tested against a different
 * convention than the draws around them. This contract pins the repair's shape: the
 * generated shader carries the translator's remap statement exactly once, as the
 * last statement of main (after every gl_Position write, including the wide-line
 * widening's, whose near-plane test is written in GL convention), and the matrix
 * uploads in {@link Uniforms} stay unmodified, so no path is remapped twice. What
 * this does not prove: that a real device then depth-tests an FFP draw against a
 * terrain draw correctly - that is a leg's evidence.
 */
final class FfpClipDepthRemapContractTest {

    private static final String REMAP_STATEMENT =
            "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;";

    private static final String GENERATOR_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VertexShaderGenerator.java";
    private static final String UNIFORMS_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java";
    private static final String TRANSLATOR_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/shader/ModGlslTranslator.java";

    @BeforeEach
    void resetClipControl() {
        ClipControlState.current().resetForTest();
    }

    @AfterEach
    void resetClipControlAfter() {
        ClipControlState.current().resetForTest();
    }

    @Test
    void everyVariantRemapsExactlyOnceAsTheLastStatementOfMain() {
        assertRemapShape(VertexKey.fromPacked(0L), "plain");
        for (Instancing kind : Instancing.VALUES) {
            assertRemapShape(
                    VertexKey.fromPacked(VertexKey.withInstancing(0L, kind)),
                    "instancing " + kind);
        }
        assertRemapShape(VertexKey.fromPacked(bitWhere(VertexKey::lineQuads)), "line quads");
        assertRemapShape(VertexKey.fromPacked(bitWhere(VertexKey::lineStipple)), "line stipple");
        assertRemapShape(
                VertexKey.fromPacked(bitWhere(VertexKey::fogEnabled) | bitWhere(VertexKey::clipPlanesEnabled)),
                "fog + clip planes");
    }

    private static void assertRemapShape(VertexKey key, String variant) {
        String shader = VertexShaderGenerator.generate(key);
        assertEquals(1, countOccurrences(shader, REMAP_STATEMENT),
                variant + ": the generated shader remaps clip depth exactly once");
        int remap = shader.indexOf(REMAP_STATEMENT);
        int lastWrite = shader.lastIndexOf("gl_Position =");
        assertTrue(lastWrite >= 0, variant + ": the generated shader writes gl_Position");
        assertTrue(remap > lastWrite,
                variant + ": the remap follows the last gl_Position write, so the wide-line "
                        + "widening and the instancing head keep their GL-convention inputs");
        assertTrue(shader.endsWith(REMAP_STATEMENT + "\n}\n"),
                variant + ": the remap is the last statement of main");
    }

    @Test
    void theRemapStatementMatchesTheTranslatorsForm() {
        // The consistency contract executed rather than grepped: run the real translator on a
        // passthrough pair and read the statement out of its vertex output. The generator half
        // of this file executes the FFP emission against the same constant, so a form drift on
        // either side fails one of the two executions with the actual generated text in hand.
        org.soutalab.facet.vulkan.shader.ModGlslTranslator.Result result =
                org.soutalab.facet.vulkan.shader.ModGlslTranslator.translateDirect(
                        "#version 120\nattribute vec2 position;\n"
                                + "void main() { gl_Position = vec4(position, 0.0, 1.0); }",
                        "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }");
        assertTrue(result.failure() == null, "the passthrough pair translates: " + result.failure());
        assertTrue(result.vertex().contains(REMAP_STATEMENT),
                "the guest-shader translator appends the same remap statement; "
                        + "if its form changes, the FFP form must change with it");
    }

    @Test
    void uniformUploadsStayUnremapped() throws IOException {
        String uniforms = Files.readString(sourcePath(UNIFORMS_SOURCE));
        assertTrue(!uniforms.contains("remapClipDepth") && !uniforms.contains("ClipDepth"),
                "Uniforms must not remap the matrices it uploads: the shader-side remap "
                        + "is the FFP path's only remap, a second one would double-apply it");
        assertTrue(uniforms.contains("proj.get(mat4Buf);"),
                "the projection is still uploaded as tracked, unmodified");
        assertTrue(uniforms.contains("proj.mul(mv, mvpMatrix);"),
                "the MVP is still the plain projection * modelView product");
    }

    @Test
    void zeroToOneSkipsFfpClipDepthRemap() {
        String plain = VertexShaderGenerator.generate(VertexKey.fromPacked(0L));
        assertTrue(plain.contains(REMAP_STATEMENT), "default mode keeps the FFP remap");

        assertTrue(ClipControlState.current().clipControl(
                ClipControlState.LOWER_LEFT, ClipControlState.ZERO_TO_ONE));
        String zto = VertexShaderGenerator.generate(VertexKey.fromPacked(0L));
        assertFalse(zto.contains(REMAP_STATEMENT), "ZERO_TO_ONE: the FFP remap is skipped");
    }

    @Test
    void vertexKeyZeroToOneBitSeparatesCacheSlots() {
        VertexKey neg = VertexKey.fromPacked(VertexKey.withClipDepthZeroToOne(0L, false));
        VertexKey zto = VertexKey.fromPacked(VertexKey.withClipDepthZeroToOne(0L, true));
        assertFalse(neg.clipDepthZeroToOne());
        assertTrue(zto.clipDepthZeroToOne());
        assertFalse(neg.pack() == zto.pack(),
                "ShaderCache keys must differ between NEGATIVE_ONE_TO_ONE and ZERO_TO_ONE");

        // Even with ClipControlState reset to NEGATIVE_ONE_TO_ONE, generating from the ZERO_TO_ONE key skips remap.
        ClipControlState.current().resetForTest();
        assertFalse(VertexShaderGenerator.generate(zto).contains(REMAP_STATEMENT));
        assertTrue(VertexShaderGenerator.generate(neg).contains(REMAP_STATEMENT));
    }

    @Test
    void generatorSourceHasExactlyOneRemapSeat() throws IOException {
        String generator = Files.readString(sourcePath(GENERATOR_SOURCE));
        assertEquals(1, countOccurrences(generator, REMAP_STATEMENT),
                "the remap lives at exactly one seat in the generator (the end-of-main "
                        + "epilogue); a second seat at a position assignment would remap "
                        + "some paths twice");
    }

    /** Finds the single VertexKey bit that flips the probed flag, without depending on bit positions. */
    private static long bitWhere(Predicate<VertexKey> probe) {
        for (int i = 0; i < 64; i++) {
            if (probe.test(VertexKey.fromPacked(1L << i))) {
                return 1L << i;
            }
        }
        throw new AssertionError("no single VertexKey bit flips the probed flag");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static Path sourcePath(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException(
                "cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
