package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next95 scratch contract for the sampler border-color readback
 * (fresh census on main 35dacc5b7, after perfnext4 = PR #2421 landed).
 * {@code DirectGlResourceStore.getSamplerBorderColorI} /
 * {@code getSamplerBorderColor} paid one {@code int[4]} / {@code float[4]}
 * allocation (a fresh zero array or a clone of the record) on every
 * {@code glGetSamplerParameter} border-color query. Every production
 * consumer reads the four components synchronously into the guest's output
 * buffer immediately after the call and retains nothing: the
 * {@code GLSMTextures} buffer forms (through {@code readSamplerParameteriv}
 * / {@code readSamplerParameterfv}), the capture name router in
 * {@code DirectGlCaptureEntry}, and the GL-less hint's sampler query in
 * {@code FacetGllessHint}. None of them can re-enter the resolution between
 * the call and the reads, so those consumers now read the store's shared
 * per-thread refill scratches; the copying getters keep their copy
 * semantics for every other caller, and the recorded arrays are copied in,
 * never handed out.
 * <p>
 * The execution tests drive the production store. The wiring assertions
 * are source pins, and say so per AGENTS.md: which getter form a consumer
 * calls is a wiring shape no device-free execution can observe (the routes
 * need a live capture dispatch), so the shape itself is the contract there.
 */
final class DirectGlSamplerBorderScratchContractTest {

    private static final int GL_TEXTURE_BORDER_COLOR = 0x1004;

    private static final String TEXTURES =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java";
    private static final String CAPTURE_ENTRY =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java";
    private static final String GLLESS_HINT =
            "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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
        return direct;
    }

    private static DirectGlResourceStore store() {
        return new DirectGlResourceStore(new DirectGlRuntime());
    }

    @Test
    void theScratchesAreOneSharedInstancePerThread() {
        DirectGlResourceStore store = store();
        int sampler = store.genSamplers();
        assertSame(store.samplerBorderColorIScratch(sampler), store.samplerBorderColorIScratch(sampler),
                "the int border scratch must be one shared instance per thread");
        assertSame(store.samplerBorderColorScratch(sampler), store.samplerBorderColorScratch(sampler),
                "the float border scratch must be one shared instance per thread");
    }

    @Test
    void theScratchesResolveExactlyLikeTheCopyingGetters() {
        DirectGlResourceStore store = store();
        int sampler = store.genSamplers();
        store.samplerParameteriv(sampler, GL_TEXTURE_BORDER_COLOR, new int[]{10, 20, 30, 40});
        store.samplerParameterfv(sampler, GL_TEXTURE_BORDER_COLOR, new float[]{0.25f, 0.5f, 0.75f, 1.0f});
        assertArrayEquals(store.getSamplerBorderColorI(sampler), store.samplerBorderColorIScratch(sampler));
        assertArrayEquals(store.getSamplerBorderColor(sampler), store.samplerBorderColorScratch(sampler));
        assertArrayEquals(new int[]{10, 20, 30, 40}, store.samplerBorderColorIScratch(sampler));
        assertArrayEquals(new float[]{0.25f, 0.5f, 0.75f, 1.0f}, store.samplerBorderColorScratch(sampler));
    }

    @Test
    void absentSamplersResolveToZerosOnBothForms() {
        DirectGlResourceStore store = store();
        int sampler = store.genSamplers();
        assertArrayEquals(new int[4], store.samplerBorderColorIScratch(sampler));
        assertArrayEquals(new float[4], store.samplerBorderColorScratch(sampler));
        assertArrayEquals(new int[4], store.samplerBorderColorIScratch(999_999));
        assertArrayEquals(new float[4], store.samplerBorderColorScratch(999_999));
    }

    @Test
    void theScratchesAreFullyRefilledOnEveryCallAndNeverHandOutTheRecord() {
        DirectGlResourceStore store = store();
        int first = store.genSamplers();
        int second = store.genSamplers();
        store.samplerParameteriv(first, GL_TEXTURE_BORDER_COLOR, new int[]{1, 2, 3, 4});
        store.samplerParameterfv(first, GL_TEXTURE_BORDER_COLOR, new float[]{1f, 2f, 3f, 4f});
        int[] intFirst = store.samplerBorderColorIScratch(first);
        float[] floatFirst = store.samplerBorderColorScratch(first);
        int[] intSecond = store.samplerBorderColorIScratch(second);
        float[] floatSecond = store.samplerBorderColorScratch(second);
        assertSame(intFirst, intSecond, "a refill reuses the same int scratch instance");
        assertSame(floatFirst, floatSecond, "a refill reuses the same float scratch instance");
        assertArrayEquals(new int[4], intSecond,
                "an unrecorded sampler must fully overwrite the previous refill with zeros");
        assertArrayEquals(new float[4], floatSecond,
                "an unrecorded sampler must fully overwrite the previous refill with zeros");
        assertNotSame(intSecond, store.samplers.get(first).borderColorI,
                "the recorded int array itself must never be handed out");
        assertNotSame(floatSecond, store.samplers.get(first).borderColor,
                "the recorded float array itself must never be handed out");
    }

    @Test
    void theCopyingGettersStillReturnAFreshCopyPerCall() {
        DirectGlResourceStore store = store();
        int sampler = store.genSamplers();
        store.samplerParameteriv(sampler, GL_TEXTURE_BORDER_COLOR, new int[]{5, 6, 7, 8});
        store.samplerParameterfv(sampler, GL_TEXTURE_BORDER_COLOR, new float[]{5f, 6f, 7f, 8f});
        int[] a = store.getSamplerBorderColorI(sampler);
        int[] b = store.getSamplerBorderColorI(sampler);
        assertNotSame(a, b, "the copying int getter keeps copy semantics");
        assertNotSame(a, store.samplerBorderColorIScratch(sampler));
        float[] x = store.getSamplerBorderColor(sampler);
        float[] y = store.getSamplerBorderColor(sampler);
        assertNotSame(x, y, "the copying float getter keeps copy semantics");
        assertNotSame(x, store.samplerBorderColorScratch(sampler));
        a[0] = -1;
        x[0] = -1f;
        assertArrayEquals(new int[]{5, 6, 7, 8}, store.getSamplerBorderColorI(sampler),
                "mutating a returned copy must not disturb the record");
        assertArrayEquals(new float[]{5f, 6f, 7f, 8f}, store.getSamplerBorderColor(sampler),
                "mutating a returned copy must not disturb the record");
    }

    @Test
    void theSynchronousConsumersReadThroughTheScratchForms() throws IOException {
        String textures = read(TEXTURES);
        int ivStart = textures.indexOf("public static void glGetSamplerParameteriv(int sampler, int pname, IntBuffer params)");
        int ivEnd = textures.indexOf("public static int[] glGetSamplerBorderColorI", ivStart);
        assertTrue(ivStart >= 0 && ivEnd > ivStart, "GLSMTextures int buffer-form window must be found");
        String ivBody = textures.substring(ivStart, ivEnd);
        assertTrue(ivBody.contains("EXECUTOR.getSamplerBorderColorIScratch(sampler)"),
                "the int buffer form must resolve the border color through the scratch form");
        assertTrue(!ivBody.contains("EXECUTOR.getSamplerBorderColorI(sampler)"),
                "the int buffer form must not pay the copying getter per query");

        int fvStart = textures.indexOf("public static void glGetSamplerParameterfv(int sampler, int pname, FloatBuffer params)");
        int fvEnd = textures.indexOf("public static void glBindTextures(int first, IntBuffer textures)", fvStart);
        assertTrue(fvStart >= 0 && fvEnd > fvStart, "GLSMTextures float buffer-form window must be found");
        String fvBody = textures.substring(fvStart, fvEnd);
        assertTrue(fvBody.contains("EXECUTOR.getSamplerBorderColorScratch(sampler)"),
                "the float buffer form must resolve the border color through the scratch form");
        assertTrue(!fvBody.contains("EXECUTOR.getSamplerBorderColor(sampler)"),
                "the float buffer form must not pay the copying getter per query");

        String capture = read(CAPTURE_ENTRY);
        assertTrue(capture.contains("GLSMTextures.facet$getSamplerBorderColorIScratch(obj)"),
                "the capture router must resolve the int border color through the scratch form");
        assertTrue(capture.contains("GLSMTextures.facet$getSamplerBorderColorScratch(obj)"),
                "the capture router must resolve the float border color through the scratch form");
        assertTrue(!capture.contains("GLSMTextures.glGetSamplerBorderColorI(obj)")
                        && !capture.contains("GLSMTextures.glGetSamplerBorderColor(obj)"),
                "the capture router must not pay the copying getters per query");

        String hint = read(GLLESS_HINT);
        int hintStart = hint.indexOf("public static void glGetSamplerParameter(int sampler, int pname, long out, boolean asFloat)");
        int hintEnd = hint.indexOf("/** Raw unmodelled getters", hintStart);
        assertTrue(hintStart >= 0 && hintEnd > hintStart, "FacetGllessHint sampler-query window must be found");
        String hintBody = hint.substring(hintStart, hintEnd);
        assertTrue(hintBody.contains("GLSMTextures.facet$getSamplerBorderColorScratch(sampler)"),
                "the GL-less hint must resolve the float border color through the scratch form");
        assertTrue(hintBody.contains("GLSMTextures.facet$getSamplerBorderColorIScratch(sampler)"),
                "the GL-less hint must resolve the int border color through the scratch form");
        assertTrue(!hintBody.contains("GLSMTextures.glGetSamplerBorderColor(")
                        && !hintBody.contains("GLSMTextures.glGetSamplerBorderColorI("),
                "the GL-less hint must not pay the copying getters per query");
    }
}
