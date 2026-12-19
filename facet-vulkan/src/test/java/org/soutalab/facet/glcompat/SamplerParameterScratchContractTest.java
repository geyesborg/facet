package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next87 scratch contract for the {@code glSamplerParameter}
 * vector marshalling family (fresh census on main 96f48a631, after the
 * next76-next86 seats landed). Three sites allocated a fresh
 * {@code int[n]} / {@code float[n]} on every call: the Buffer forms in
 * {@link GLSMTextures} (through its readInts / readFloats helpers) and
 * the {@code glSamplerParameteriv/Iiv/Iuiv} and
 * {@code glSamplerParameterfv} cases of the capture name router in
 * {@code DirectGlCaptureNoopRouter}. They now refill a thread-local
 * fixed {@code int[4]} / {@code float[4]} scratch pair owned by
 * GLSMTextures.
 * <p>
 * The consumer proof, from the originals: both families converge on
 * {@code DirectGlExecutor.samplerParameteriv / samplerParameterfv} (the
 * sole EXECUTOR), which delegates to
 * {@code DirectGlResourceStore}. The store reads {@code params[0]} for
 * scalar pnames and {@code Arrays.copyOf(params, 4)} for the border
 * color - synchronously, never retaining the passed array, storing it
 * in a field, or re-entering a marshalling site. The border branch only
 * runs when the pname is GL_TEXTURE_BORDER_COLOR, which is exactly
 * when both marshalling families use width four, so the fixed-size
 * scratch preserves the copy semantics. The pair is thread-local
 * because capture arrivals are not confined to one thread (the
 * ClientArrayRange precedent).
 * <p>
 * The execution tests drive the production fill helpers. One assertion
 * set is a source pin, and says so per AGENTS.md: which arrays the
 * marshalling sites pass is a wiring shape no device-free execution can
 * observe (the routes need a live capture dispatch), so the shape
 * itself is the contract there.
 */
class SamplerParameterScratchContractTest {

    private static final String TEXTURES =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLSMTextures.java";
    private static final String ROUTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureNoopRouter.java";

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

    @Test
    void theScratchPairIsFixedSizeAndSharedPerThread() {
        assertEquals(4, GLSMTextures.facet$samplerIntScratch().length);
        assertEquals(4, GLSMTextures.facet$samplerFloatScratch().length);
        assertSame(GLSMTextures.facet$samplerIntScratch(), GLSMTextures.facet$samplerIntScratch(),
                "the int scratch must be one shared instance per thread");
        assertSame(GLSMTextures.facet$samplerFloatScratch(), GLSMTextures.facet$samplerFloatScratch(),
                "the float scratch must be one shared instance per thread");
    }

    @Test
    void theIntFillReadsAbsolutelyAndStopsAtTheWidth() {
        IntBuffer params = IntBuffer.wrap(new int[] {10, 11, 12, 13, 14});
        params.position(1);
        int[] out = GLSMTextures.facet$fillSamplerInts(params, 4);
        assertSame(GLSMTextures.facet$samplerIntScratch(), out);
        assertEquals(11, out[0]);
        assertEquals(12, out[1]);
        assertEquals(13, out[2]);
        assertEquals(14, out[3]);
        assertEquals(1, params.position(), "the fill must not move the guest buffer position");
        IntBuffer shortParams = IntBuffer.wrap(new int[] {7, 8});
        int[] refilled = GLSMTextures.facet$fillSamplerInts(shortParams, 4);
        assertEquals(7, refilled[0]);
        assertEquals(8, refilled[1]);
        assertEquals(13, refilled[2], "slots past the guest's remaining count keep the prior refill");
    }

    @Test
    void theFloatFillReadsAbsolutelyAndStopsAtTheWidth() {
        FloatBuffer params = FloatBuffer.wrap(new float[] {0.5f, 1.5f, 2.5f});
        params.position(1);
        float[] out = GLSMTextures.facet$fillSamplerFloats(params, 2);
        assertSame(GLSMTextures.facet$samplerFloatScratch(), out);
        assertEquals(1.5f, out[0]);
        assertEquals(2.5f, out[1]);
        assertEquals(1, params.position(), "the fill must not move the guest buffer position");
    }

    @Test
    void theMarshallingSitesRefillTheScratch() throws IOException {
        String textures = read(TEXTURES);
        assertFalse(textures.contains("int[] values = new int[n];"),
                "the Buffer-form int marshalling must not allocate per call");
        assertFalse(textures.contains("float[] values = new float[n];"),
                "the Buffer-form float marshalling must not allocate per call");
        assertTrue(textures.contains("return facet$fillSamplerInts(params, n);"),
                "the Buffer-form int marshalling must refill the shared scratch");
        assertTrue(textures.contains("return facet$fillSamplerFloats(params, n);"),
                "the Buffer-form float marshalling must refill the shared scratch");
        String router = read(ROUTER);
        assertFalse(router.contains("int[] values = new int[n];"),
                "the name router must not allocate its sampler int array per call");
        assertFalse(router.contains("float[] values = new float[n];"),
                "the name router must not allocate its sampler float array per call");
        assertTrue(router.contains("GLSMTextures.facet$samplerIntScratch()"),
                "the name router must refill the shared int scratch");
        assertTrue(router.contains("GLSMTextures.facet$samplerFloatScratch()"),
                "the name router must refill the shared float scratch");
    }
}
