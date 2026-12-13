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
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

/**
 * The end-to-end clip-depth contract of the FFP vertex shader (#1542 / seam census C-1):
 * every FFP program compiles through {@link Program#create} -> {@code DirectGlProgramStore} ->
 * {@code DirectGlShaderCompiler} -> {@link ModGlslTranslator#translateDirect}, which wraps
 * {@code main()} into {@code facet_user_main()} and appends the single GL {@code [-1, 1]} to
 * Vulkan {@code [0, 1]} remap (honoring {@code GL_ZERO_TO_ONE}).
 *
 * <p>{@link VertexShaderGenerator} must therefore emit pure GL-convention {@code gl_Position}
 * with <b>zero</b> remap statements: emitting a remap in the generator as well double-remapped
 * every Lane 3 FFP draw into {@code [0.5, 1.0]} (~2x true depth), causing vehicles and other FFP
 * geometry to disappear behind nearby terrain depending on viewing direction.
 */
final class FfpClipDepthRemapContractTest {

    private static final String REMAP_STATEMENT =
            "gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;";

    private static final String GENERATOR_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/VertexShaderGenerator.java";
    private static final String UNIFORMS_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/Uniforms.java";

    private static final String MINIMAL_FRAG =
            "#version 330 core\nout vec4 fragColor;\nvoid main() { fragColor = vec4(1.0); }\n";

    @BeforeEach
    void resetClipControl() {
        ClipControlState.current().resetForTest();
    }

    @AfterEach
    void resetClipControlAfter() {
        ClipControlState.current().resetForTest();
    }

    @Test
    void everyVariantTranslatesWithExactlyOneRemapAndNoDoubleRemap() {
        assertTranslatedRemapShape(VertexKey.fromPacked(0L), "plain");
        for (Instancing kind : Instancing.VALUES) {
            assertTranslatedRemapShape(
                    VertexKey.fromPacked(VertexKey.withInstancing(0L, kind)),
                    "instancing " + kind);
        }
        assertTranslatedRemapShape(VertexKey.fromPacked(bitWhere(VertexKey::lineQuads)), "line quads");
        assertTranslatedRemapShape(VertexKey.fromPacked(bitWhere(VertexKey::lineStipple)), "line stipple");
        assertTranslatedRemapShape(
                VertexKey.fromPacked(bitWhere(VertexKey::fogEnabled) | bitWhere(VertexKey::clipPlanesEnabled)),
                "fog + clip planes");
    }

    private static void assertTranslatedRemapShape(VertexKey key, String variant) {
        String rawVertex = VertexShaderGenerator.generate(key);
        assertEquals(0, countOccurrences(rawVertex, REMAP_STATEMENT),
                variant + ": VertexShaderGenerator must not pre-remap clip depth (ModGlslTranslator owns the single remap)");
        int lastWrite = rawVertex.lastIndexOf("gl_Position =");
        assertTrue(lastWrite >= 0, variant + ": the generated shader writes gl_Position");

        ModGlslTranslator.Result translated = ModGlslTranslator.translateDirect(rawVertex, MINIMAL_FRAG);
        assertTrue(translated.ok(), variant + ": FFP shader pair must translate cleanly: " + translated.failure());
        assertEquals(1, countOccurrences(translated.vertex(), REMAP_STATEMENT),
                variant + ": translated FFP vertex shader must remap clip depth exactly once (never twice)");
        assertTrue(translated.vertex().endsWith("    " + REMAP_STATEMENT + "\n}\n"),
                variant + ": the single remap sits at the end of the translator's wrapper main()");
    }

    @Test
    void uniformUploadsStayUnremapped() throws IOException {
        String uniforms = Files.readString(sourcePath(UNIFORMS_SOURCE));
        assertTrue(!uniforms.contains("remapClipDepth") && !uniforms.contains("ClipDepth"),
                "Uniforms must not remap the matrices it uploads: the translator-side remap "
                        + "is the FFP path's only remap, a second one would double-apply it");
        assertTrue(uniforms.contains("proj.get(mat4Buf);"),
                "the projection is still uploaded as tracked, unmodified");
        assertTrue(uniforms.contains("proj.mul(mv, mvpMatrix);"),
                "the MVP is still the plain projection * modelView product");
    }

    @Test
    void zeroToOneSkipsTranslatedFfpClipDepthRemap() {
        String rawVertex = VertexShaderGenerator.generate(VertexKey.fromPacked(0L));
        ModGlslTranslator.Result plain = ModGlslTranslator.translateDirect(rawVertex, MINIMAL_FRAG);
        assertTrue(plain.ok(), () -> "plain FFP pair translates: " + plain.failure());
        assertEquals(1, countOccurrences(plain.vertex(), REMAP_STATEMENT),
                "default NEGATIVE_ONE_TO_ONE mode has exactly one remap after translation");

        assertTrue(ClipControlState.current().clipControl(
                ClipControlState.LOWER_LEFT, ClipControlState.ZERO_TO_ONE));
        ModGlslTranslator.Result zto = ModGlslTranslator.translateDirect(rawVertex, MINIMAL_FRAG);
        assertTrue(zto.ok(), () -> "ZERO_TO_ONE FFP pair translates: " + zto.failure());
        assertEquals(0, countOccurrences(zto.vertex(), REMAP_STATEMENT),
                "ZERO_TO_ONE: translated FFP vertex shader has zero remaps");
    }

    @Test
    void vertexKeyZeroToOneBitSeparatesCacheSlots() {
        VertexKey neg = VertexKey.fromPacked(VertexKey.withClipDepthZeroToOne(0L, false));
        VertexKey zto = VertexKey.fromPacked(VertexKey.withClipDepthZeroToOne(0L, true));
        assertFalse(neg.clipDepthZeroToOne());
        assertTrue(zto.clipDepthZeroToOne());
        assertFalse(neg.pack() == zto.pack(),
                "ShaderCache keys must differ between NEGATIVE_ONE_TO_ONE and ZERO_TO_ONE");
    }

    @Test
    void generatorSourceHasZeroRemapSeats() throws IOException {
        String generator = Files.readString(sourcePath(GENERATOR_SOURCE));
        assertEquals(0, countOccurrences(generator, REMAP_STATEMENT),
                "VertexShaderGenerator must not emit a clip-depth remap because every FFP shader "
                        + "passes through ModGlslTranslator.translateDirect which owns the single remap");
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
